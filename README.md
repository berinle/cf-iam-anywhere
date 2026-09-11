# Cloud Foundry + AWS IAM Roles Anywhere + S3 Demo

Minimal Node.js application demonstrating how to use Cloud Foundry instance identity credentials with AWS IAM Roles Anywhere to obtain temporary AWS credentials for S3 access.

> **Java / Spring Boot?** See [`java/`](java/README.md) for the same demo built on the
> [IAM Roles Anywhere plugin for the AWS SDK for Java v2](https://github.com/aws-sdk-plugin/roles-anywhere-java),
> which resolves credentials in-process with no signing helper binary. The Node.js app below
> still needs the helper: AWS only ships the plugin for Java.

## Architecture

```
Cloud Foundry App Instance
  ├─ CF_INSTANCE_CERT (X.509 certificate)
  ├─ CF_INSTANCE_KEY (Private key)
  └─ AWS Signing Helper
       ↓
   IAM Roles Anywhere
       ↓
   Temporary AWS Credentials
       ↓
   S3 Bucket (read/write only)
```

## Prerequisites

### AWS Setup

1. **Get Cloud Foundry CA Certificate**
   - Contact your CF platform operator for the CA certificate
   - This is needed to create the trust anchor

2. **Create IAM Roles Anywhere Trust Anchor**
   ```bash
   # In AWS Console or CLI
   # IAM Roles Anywhere → Trust Anchors → Create
   # Upload your CF CA certificate (PEM format)
   ```

3. **Create IAM Role**

   Trust Policy:
   ```json
   {
     "Version": "2012-10-17",
     "Statement": [
       {
         "Effect": "Allow",
         "Principal": {
           "Service": "rolesanywhere.amazonaws.com"
         },
         "Action": [
           "sts:AssumeRole",
           "sts:SetSourceIdentity",
           "sts:TagSession"
         ]
       }
     ]
   }
   ```

   S3 Permissions Policy (replace `YOUR-BUCKET-NAME`):
   ```json
   {
     "Version": "2012-10-17",
     "Statement": [
       {
         "Effect": "Allow",
         "Action": [
           "s3:ListBucket"
         ],
         "Resource": "arn:aws:s3:::YOUR-BUCKET-NAME"
       },
       {
         "Effect": "Allow",
         "Action": [
           "s3:GetObject",
           "s3:PutObject"
         ],
         "Resource": "arn:aws:s3:::YOUR-BUCKET-NAME/*"
       }
     ]
   }
   ```

4. **Create IAM Roles Anywhere Profile**
   ```bash
   # In AWS Console or CLI
   # IAM Roles Anywhere → Profiles → Create
   # Link the profile to your trust anchor and role
   ```

5. **Create S3 Bucket**
   ```bash
   aws s3 mb s3://your-bucket-name --region us-east-1
   ```

### Cloud Foundry Setup

1. **Update manifest.yml**

   Replace placeholders with your actual values:
   - `IAM_ROLE_ARN`
   - `IAM_TRUST_ANCHOR_ARN`
   - `IAM_PROFILE_ARN`
   - `S3_BUCKET_NAME`
   - `AWS_REGION`

## Deployment

```bash
# Install dependencies locally (optional, for testing)
npm install

# Push to Cloud Foundry
cf push

# The postinstall script will automatically download the AWS signing helper binary
```

## Usage

Once deployed, the app exposes the following endpoints:

### Health Check
```bash
curl https://your-app-url.com/health
```

### View Configuration
```bash
curl https://your-app-url.com/info
```

### Test S3 Access (List Objects)
```bash
curl https://your-app-url.com/test-s3
```

### Upload Test File to S3
```bash
curl -X POST https://your-app-url.com/upload
```

## How It Works

1. **CF Instance Identity**: Cloud Foundry automatically provides each app instance with:
   - X.509 certificate at `$CF_INSTANCE_CERT`
   - Private key at `$CF_INSTANCE_KEY`
   - Certificates auto-rotate (typically every 24 hours)

2. **AWS Signing Helper**: The `aws_signing_helper` binary:
   - Reads the CF certificate and private key
   - Calls IAM Roles Anywhere CreateSession API
   - Returns temporary AWS credentials (AccessKeyId, SecretAccessKey, SessionToken)

3. **S3 Access**: The app hands the helper to the AWS SDK as a credentials provider:
   - One S3 client is created at startup with `credentials: getTemporaryCredentials`
   - The SDK caches the returned credentials and calls the helper again only when they are
     within 5 minutes of the `Expiration` it returned, so the helper runs about once an hour
     per instance rather than once per request
   - Every refresh re-reads `$CF_INSTANCE_CERT` / `$CF_INSTANCE_KEY`, so rotated certs are picked up

## Security Features

✅ **No Long-Term Credentials**: No AWS access keys stored anywhere
✅ **Automatic Rotation**: CF certificates rotate automatically
✅ **Temporary Credentials**: AWS credentials expire after 1 hour
✅ **Least Privilege**: IAM role scoped to single S3 bucket only
✅ **Certificate-Based Auth**: X.509 certificates validated by AWS

## Troubleshooting

### Error: "Missing required environment variables"
- Check that all environment variables in manifest.yml are set correctly

### Error: "Certificate file not found"
- Ensure app is running on Cloud Foundry (not locally)
- CF instance identity is only available in CF environment

### Error: "Failed to obtain credentials"
- Verify trust anchor is configured with correct CF CA certificate
- Check IAM role trust policy allows rolesanywhere.amazonaws.com
- Verify profile links trust anchor and role correctly
- Check CloudWatch logs for detailed error messages

### Error: "Access Denied" on S3 operations
- Verify IAM role has correct S3 permissions
- Check bucket name matches configuration
- Ensure bucket exists in specified region

## Files

- `app.js` - Main application logic
- `package.json` - Dependencies and scripts
- `manifest.yml` - Cloud Foundry deployment configuration
- `download-helper.sh` - Script to download AWS signing helper binary
- `.cfignore` - Files to exclude from CF deployment

## License

MIT
