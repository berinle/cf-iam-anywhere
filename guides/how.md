
## How does it work? 

  The Flow

  1. Cloud Foundry Provides the Credentials

  When your app runs on Tanzu CF, the platform automatically injects:
  - CF_INSTANCE_CERT env var → path to /etc/cf-instance-credentials/instance.crt
  - CF_INSTANCE_KEY env var → path to /etc/cf-instance-credentials/instance.key

  These files contain:
  - Certificate: X.509 certificate with your app's identity (org GUID, space GUID, app GUID, instance GUID)
  - Private Key: RSA private key corresponding to the certificate

  2. Your App Calls AWS Signing Helper

  In app.js, getTemporaryCredentials() is registered as the S3 client's credentials
  provider. The AWS SDK calls it the first time /test-s3 or /upload needs credentials,
  and again only when the cached credentials are within 5 minutes of expiring:

  execFileSync(helperPath, [
    'credential-process',
    '--certificate', certPath,          // CF_INSTANCE_CERT
    '--private-key', keyPath,           // CF_INSTANCE_KEY
    '--role-arn', roleArn,
    '--trust-anchor-arn', trustAnchorArn,
    '--profile-arn', profileArn
  ]);

  3. AWS Signing Helper Does the Magic

  The aws_signing_helper binary:

  1. Reads the certificate and private key from the CF paths
  2. Creates a signed request to AWS IAM Roles Anywhere CreateSession API
  3. Uses the private key to cryptographically sign the request (proving you possess the key matching the certificate)
  4. Sends the certificate along with the signed request to AWS

  4. AWS IAM Roles Anywhere Validates

  AWS receives the request and:

  1. Checks the certificate signature against the Trust Anchor CA certificate
    - Trust Anchor has: "Diego Instance Identity Intermediate CA"
    - Instance cert is signed by: "Diego Instance Identity Intermediate CA"
    - ✅ Signature validates → Certificate is authentic
  2. Verifies the request signature using the public key from the certificate
    - Proves you possess the private key matching the certificate
    - ✅ Signature matches → Requester has the private key
  3. Checks IAM Role trust policy
    - Trust policy says: "Allow rolesanywhere.amazonaws.com to assume this role"
    - ✅ Policy allows it
  4. Checks the IAM Roles Anywhere Profile
    - Profile links the Trust Anchor to the IAM Role
    - ✅ Profile is valid
  5. Issues temporary credentials
    - Returns: AccessKeyId, SecretAccessKey, SessionToken
    - Valid for: 1 hour (configurable)

  5. Your App Uses the Temp Credentials

  // app.js
  const s3Client = new S3Client({
    region: process.env.AWS_REGION || 'us-east-1',
    credentials: getTemporaryCredentials   // returns { accessKeyId, secretAccessKey, sessionToken, expiration }
  });

  Because the provider returns an `expiration`, the SDK memoizes the credentials and
  re-runs the helper only when they are about to expire. One client, created once,
  serves every request.

  Java note: the Spring Boot variant in java/ replaces steps 2-3 with the IAM Roles
  Anywhere SDK plugin, which does the CreateSession signing inside the JVM.

  Why This Works (The Security Model)

  CF Instance Cert/Key        Trust Anchor (AWS)
        |                           |
        |                    Diego Intermediate CA
        |                      (public cert only)
        |                           |
        +------ Proves Identity ----+
        |                           |
        |                           ↓
     Private Key -----> Signs Request -----> AWS Validates
     (proves you                            against CA cert
      own the cert)                         (proves cert is
                                             legitimate)

  The certificate proves WHO you are (app identity from CF)
  The private key proves YOU ARE THAT IDENTITY (cryptographic proof)
  The trust anchor validates BOTH (CA signature validation)

  Certificate Details

  The CF instance certificate contains identity metadata in the Subject:

  OU = app:aba6a819-234a-40a5-8db4-46936e5161b8
  OU = space:23c0772c-d374-43f4-9a52-137a09fab77f
  OU = organization:2ea2aead-7f6c-4eae-bcfe-dbae64586cfe
  CN = 28c90b89-2d29-4f9d-6a34-9c46  (instance GUID)

  AWS IAM Roles Anywhere can use these fields in trust policy conditions to restrict which apps/orgs/spaces can assume the role.

  Key Security Properties

  1. No long-term credentials: CF rotates certs automatically (every 24 hours)
  2. Short-lived AWS creds: Expire after 1 hour, must be re-requested
  3. Automatic rotation: Your app just reads $CF_INSTANCE_CERT and $CF_INSTANCE_KEY - always gets the latest
  4. Certificate-based auth: Can't be stolen/leaked like access keys (requires both cert + private key)
  5. Cryptographic proof: Private key signature proves possession without transmitting the key

  Does this clarify how the CF credentials flow through to AWS?
