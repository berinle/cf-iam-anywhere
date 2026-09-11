# Spring Boot variant: IAM Roles Anywhere SDK plugin

Same demo as the Node.js app in the parent directory, but using the
[IAM Roles Anywhere plugin for the AWS SDK for Java v2](https://github.com/aws-sdk-plugin/roles-anywhere-java)
instead of the `aws_signing_helper` binary. Credentials are resolved **in-process**:
no binary download, no subprocess, no manual refresh.

```
Cloud Foundry App Instance (JVM)
  ├─ CF_INSTANCE_CERT  (leaf cert + Diego intermediate CA, PEM)
  ├─ CF_INSTANCE_KEY   (RSA private key, PKCS#1 PEM)
  └─ RolesAnywhereCredentialsProvider ──CreateSession──▶ IAM Roles Anywhere
         │                                          │
         └──── temporary credentials (cached, auto-refreshed) ◀──┘
                     ↓
              S3Client → S3 bucket
```

## What is different from the Node.js app

| | Node.js (`../app.js`) | Java (this directory) |
|---|---|---|
| Credential source | `aws_signing_helper credential-process` subprocess | `RolesAnywhereCredentialsProvider` inside the JVM |
| Binary download at staging | yes (`download-helper.sh`, needs egress) | no |
| Refresh | AWS SDK memoizes the helper output until ~5 min before expiry | provider refreshes ~5 min before expiry (`staleTime`) |
| Cert rotation | helper re-reads files on each run | provider re-reads files on each refresh |

## The one CF-specific piece

The plugin's built-in `X509IdentityProvider.fromFiles(...)` expects a PKCS#8 key
and a single certificate. Cloud Foundry (Diego) writes:

- `$CF_INSTANCE_KEY` as **PKCS#1** (`-----BEGIN RSA PRIVATE KEY-----`)
- `$CF_INSTANCE_CERT` as the **leaf certificate followed by the intermediate CA**

`CfInstanceIdentityProvider` handles both: it wraps the PKCS#1 key in a PKCS#8
envelope using plain JDK code and passes the intermediate as the certificate
chain. Everything else is stock library usage; see `AwsConfig.java`.

## Why `credentialsProvider(...)` rather than `addPlugin(...)`

The library's `RolesAnywherePlugin` chains itself *after* whatever credentials
provider the client builder already holds, and by the time plugins run that is
the SDK default chain. In a CF container the default chain would try env vars,
`~/.aws` profiles, container credentials, and the EC2 metadata endpoint (which is
not routable there) on every refresh before reaching Roles Anywhere. Setting
`RolesAnywhereCredentialsProvider` directly on the client avoids that and keeps
error messages readable. If you prefer `addPlugin`, wrap the same provider with
`RolesAnywherePlugin.create(provider)`.

## Prerequisites

Identical AWS setup to the Node.js app (trust anchor, role, profile, bucket).
Follow `../guides/SETUP-GUIDE.md` if you have not done it yet. Locally you need
Java 17+ and Maven.

## Build

```bash
cd java
mvn package          # runs the unit tests and produces target/cf-roles-anywhere-java.jar
```

## Deploy to Cloud Foundry

```bash
cf push                      # uses manifest.yml (app name: fiddle-java)

# Configure it, same variables as the Node.js app
APP_NAME=fiddle-java
cf set-env $APP_NAME AWS_REGION us-east-1
cf set-env $APP_NAME S3_BUCKET_NAME your-bucket-name
cf set-env $APP_NAME IAM_ROLE_ARN arn:aws:iam::ACCOUNT_ID:role/TanzuCF-IAMRolesAnywhere-S3Access
cf set-env $APP_NAME IAM_TRUST_ANCHOR_ARN arn:aws:rolesanywhere:us-east-1:ACCOUNT_ID:trust-anchor/TRUST_ANCHOR_ID
cf set-env $APP_NAME IAM_PROFILE_ARN arn:aws:rolesanywhere:us-east-1:ACCOUNT_ID:profile/PROFILE_ID
cf restart $APP_NAME
```

The first `cf push` will crash-loop until the variables are set, because the
plugin validates the ARNs at startup. Alternatively uncomment the `env:` block
in `manifest.yml` before pushing.

## Troubleshooting

- **`Forbidden: Untrusted signing certificate`** — the trust anchor holds a different
  foundation's Diego intermediate CA. Every foundation has its own; compare the
  second certificate in `$CF_INSTANCE_CERT` (`cf ssh <app> -c 'cat $CF_INSTANCE_CERT'`)
  with `aws rolesanywhere get-trust-anchor`, and create one trust anchor per foundation.
  The profile and role can be shared; only `IAM_TRUST_ANCHOR_ARN` differs.
- **`Forbidden: Not authorized to set roleSessionName`** — the profile does not have
  `acceptRoleSessionName` enabled. Do not call `.roleSessionName(...)` on the provider
  (this sample does not), or enable it with `aws rolesanywhere update-profile --accept-role-session-name`.
- **`Refresh throttled — minimum refresh interval ...`** — a previous CreateSession failed
  and the library is backing off. The sample sets the back-off to 30 seconds; wait and retry.
- **`Specified unknown buildpack name`** — check `cf buildpacks`; Tanzu foundations usually
  ship `java_buildpack_offline`, others `java_buildpack`. Adjust `manifest.yml`.

## Test

```bash
APP_URL=https://$(cf app fiddle-java | awk '/routes:/ {print $2}')

curl $APP_URL/health
curl $APP_URL/info
curl $APP_URL/test-s3                      # list objects in S3_BUCKET_NAME
curl "$APP_URL/test-s3?bucket=other-bucket"
curl -X POST $APP_URL/upload               # write a test object
```

Watch the credential exchange happen once, then get reused across requests:

```bash
cf logs fiddle-java --recent | grep -i rolesanywhere
```

## Run locally (without AWS)

The unit tests cover the identity provider against a CF-shaped fixture bundle.
To boot the whole app locally, point it at the fixtures and any syntactically
valid ARNs; `/health` and `/info` work, and `/test-s3` returns a JSON error
because the fixture certificate is not trusted by any real trust anchor:

```bash
F=$PWD/src/test/resources/fixtures
CF_INSTANCE_CERT=$F/instance.crt CF_INSTANCE_KEY=$F/instance.key \
IAM_ROLE_ARN=arn:aws:iam::123456789012:role/Dummy \
IAM_TRUST_ANCHOR_ARN=arn:aws:rolesanywhere:us-east-1:123456789012:trust-anchor/11111111-1111-1111-1111-111111111111 \
IAM_PROFILE_ARN=arn:aws:rolesanywhere:us-east-1:123456789012:profile/22222222-2222-2222-2222-222222222222 \
S3_BUCKET_NAME=dummy java -jar target/cf-roles-anywhere-java.jar
```

The fixtures are throwaway, locally generated test keys with no access to anything.

## Files

- `pom.xml` — Spring Boot 4.1, AWS SDK for Java v2, `software.amazon.rolesanywhere.plugin:roles-anywhere-java`
- `src/main/java/.../AwsConfig.java` — builds the credentials provider and the `S3Client` bean
- `src/main/java/.../CfInstanceIdentityProvider.java` — reads CF instance identity (PKCS#1 key + chain)
- `src/main/java/.../S3Controller.java` — `/health`, `/info`, `/test-s3`, `/upload`
- `src/main/resources/application.properties` — maps the `IAM_*`, `S3_*`, `CF_INSTANCE_*` env vars
- `manifest.yml` — Cloud Foundry deployment (java_buildpack, fat jar)
