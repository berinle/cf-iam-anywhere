# Step-by-Step Setup Guide for Tanzu Cloud Foundry + AWS IAM Roles Anywhere

This guide walks through all manual AWS setup steps required before deploying the application to Tanzu Cloud Foundry.

## Prerequisites

- AWS CLI installed and configured
- Access to AWS Console with IAM permissions
- Access to Tanzu Cloud Foundry CLI (`cf`)
- Contact with your Tanzu platform operator

---

## Step 1: Get Tanzu Cloud Foundry CA Certificate

You need the Certificate Authority (CA) certificate that Tanzu CF uses to sign instance identity certificates.

### Option A: Ask Your Platform Operator (Recommended)

Contact your Tanzu platform administrator and request:
- The CA certificate used for CF instance identity
- Format: PEM-encoded
- They can extract this from the `credhub` or deployment manifest

### Option B: Extract from a Running App (If Permitted)

1. Deploy a temporary app to inspect the certificate chain:

```bash
# Create a simple test app
mkdir temp-cf-cert-test
cd temp-cf-cert-test

cat > manifest.yml <<EOF
applications:
- name: cert-inspector
  memory: 64M
  command: sleep 3600
  buildpacks:
    - binary_buildpack
EOF

# Create a dummy file
echo "placeholder" > Staticfile

# Deploy
cf push cert-inspector

# SSH into the container
cf ssh cert-inspector

# Inside the container, examine the certificate
cat $CF_INSTANCE_CERT

# Copy the certificate content and exit
exit
```

2. Extract the CA certificate from the chain:
   - The certificate file may contain multiple certificates
   - You need the **root CA certificate** (the last one in the chain)
   - Save it as `cf-ca-cert.pem`

3. Clean up:
```bash
cf delete cert-inspector -f
```

**Save the CA certificate to a file: `cf-ca-cert.pem`**

---

## Step 2: Create S3 Bucket

```bash
# Set your desired bucket name and region
export S3_BUCKET_NAME="my-cf-iam-anywhere-demo"
export AWS_REGION="us-east-1"

# Create the bucket
aws s3 mb s3://${S3_BUCKET_NAME} --region ${AWS_REGION}

# Verify bucket was created
aws s3 ls | grep ${S3_BUCKET_NAME}
```

---

## Step 3: Create AWS IAM Role

### 3.1: Create Trust Policy Document

Create a file named `trust-policy.json`:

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
      ],
      "Condition": {
        "StringEquals": {
          "aws:PrincipalType": "RolesAnywhereService"
        }
      }
    }
  ]
}
```

### 3.2: Create S3 Permissions Policy Document

Create a file named `s3-policy.json` (replace `YOUR-BUCKET-NAME`):

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "ListBucket",
      "Effect": "Allow",
      "Action": [
        "s3:ListBucket"
      ],
      "Resource": "arn:aws:s3:::YOUR-BUCKET-NAME"
    },
    {
      "Sid": "ReadWriteObjects",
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

**Replace `YOUR-BUCKET-NAME` with your actual bucket name:**

```bash
# Use sed to replace placeholder
sed -i '' "s/YOUR-BUCKET-NAME/${S3_BUCKET_NAME}/g" s3-policy.json

# Or manually edit the file
```

### 3.3: Create the IAM Role

```bash
# Set role name
export ROLE_NAME="TanzuCF-IAMRolesAnywhere-S3Access"

# Create the role with trust policy
aws iam create-role \
  --role-name ${ROLE_NAME} \
  --assume-role-policy-document file://trust-policy.json \
  --description "Role for Tanzu CF apps to access S3 via IAM Roles Anywhere"

# Create the inline S3 policy
aws iam put-role-policy \
  --role-name ${ROLE_NAME} \
  --policy-name S3BucketAccess \
  --policy-document file://s3-policy.json

# Get and save the Role ARN
export ROLE_ARN=$(aws iam get-role --role-name ${ROLE_NAME} --query 'Role.Arn' --output text)
echo "Role ARN: ${ROLE_ARN}"
```

**Save the Role ARN** - you'll need it later.

---

## Step 4: Create IAM Roles Anywhere Trust Anchor

### 4.1: Via AWS Console

1. Navigate to: **IAM** → **Roles Anywhere** → **Trust anchors**
2. Click **Create a trust anchor**
3. Fill in the form:
   - **Trust anchor name**: `TanzuCF-CA`
   - **Trust anchor source**: Choose **External certificate bundle**
   - **External certificate bundle**: Paste the contents of `cf-ca-cert.pem`
   - **Tags** (optional): Add tags for organization
4. Click **Create trust anchor**
5. **Copy the Trust Anchor ARN** from the details page

### 4.2: Via AWS CLI

```bash
# Create trust anchor using the CF CA certificate
aws rolesanywhere create-trust-anchor \
  --name TanzuCF-CA \
  --source sourceType=CERTIFICATE_BUNDLE,sourceData={x509CertificateData="$(cat cf-ca-cert.pem)"} \
  --enabled \
  --region ${AWS_REGION}

# Get and save the Trust Anchor ARN
export TRUST_ANCHOR_ARN=$(aws rolesanywhere list-trust-anchors \
  --query "trustAnchors[?name=='TanzuCF-CA'].trustAnchorArn" \
  --output text \
  --region ${AWS_REGION})

echo "Trust Anchor ARN: ${TRUST_ANCHOR_ARN}"
```

**Save the Trust Anchor ARN** - you'll need it later.

---

## Step 5: Create IAM Roles Anywhere Profile

### 5.1: Via AWS Console

1. Navigate to: **IAM** → **Roles Anywhere** → **Profiles**
2. Click **Create a profile**
3. Fill in the form:
   - **Profile name**: `TanzuCF-S3-Profile`
   - **Roles**: Select the role created in Step 3 (`TanzuCF-IAMRolesAnywhere-S3Access`)
   - **Session duration**: `3600` seconds (1 hour)
   - **Managed session policies** (optional): Leave empty for now
   - **Inline session policy** (optional): Leave empty for now
   - **Tags** (optional): Add tags for organization
4. Click **Create profile**
5. **Copy the Profile ARN** from the details page

### 5.2: Via AWS CLI

```bash
# Create profile
aws rolesanywhere create-profile \
  --name TanzuCF-S3-Profile \
  --role-arns ${ROLE_ARN} \
  --duration-seconds 3600 \
  --enabled \
  --region ${AWS_REGION}

# Get and save the Profile ARN
export PROFILE_ARN=$(aws rolesanywhere list-profiles \
  --query "profiles[?name=='TanzuCF-S3-Profile'].profileArn" \
  --output text \
  --region ${AWS_REGION})

echo "Profile ARN: ${PROFILE_ARN}"
```

**Save the Profile ARN** - you'll need it later.

---

## Step 6: Verify AWS Setup

Run these commands to verify everything is configured correctly:

```bash
# Display all configuration values
echo "========================================="
echo "AWS Configuration Summary"
echo "========================================="
echo "Region:             ${AWS_REGION}"
echo "S3 Bucket:          ${S3_BUCKET_NAME}"
echo "Role ARN:           ${ROLE_ARN}"
echo "Trust Anchor ARN:   ${TRUST_ANCHOR_ARN}"
echo "Profile ARN:        ${PROFILE_ARN}"
echo "========================================="

# Verify S3 bucket exists
aws s3 ls s3://${S3_BUCKET_NAME} --region ${AWS_REGION}

# Verify IAM role exists
aws iam get-role --role-name ${ROLE_NAME}

# Verify trust anchor exists
aws rolesanywhere get-trust-anchor \
  --trust-anchor-id $(echo ${TRUST_ANCHOR_ARN} | awk -F'/' '{print $NF}') \
  --region ${AWS_REGION}

# Verify profile exists
aws rolesanywhere get-profile \
  --profile-id $(echo ${PROFILE_ARN} | awk -F'/' '{print $NF}') \
  --region ${AWS_REGION}
```

---

## Step 7: Update Application Configuration

Now update the `manifest.yml` file with your actual ARN values:

```bash
# Navigate to your application directory
cd /Users/berinle/workspace/cf-demos/iam-anywhere

# Create a backup of the original manifest
cp manifest.yml manifest.yml.backup

# Update manifest.yml with actual values
cat > manifest.yml <<EOF
---
applications:
- name: cf-iam-anywhere-s3
  memory: 256M
  instances: 1
  buildpacks:
    - nodejs_buildpack
  command: node app.js
  env:
    # AWS IAM Roles Anywhere Configuration
    IAM_ROLE_ARN: "${ROLE_ARN}"
    IAM_TRUST_ANCHOR_ARN: "${TRUST_ANCHOR_ARN}"
    IAM_PROFILE_ARN: "${PROFILE_ARN}"

    # S3 Configuration
    S3_BUCKET_NAME: "${S3_BUCKET_NAME}"
    AWS_REGION: "${AWS_REGION}"
EOF

# Verify the updated manifest
cat manifest.yml
```

---

## Step 8: Deploy to Tanzu Cloud Foundry

```bash
# Login to Tanzu CF (if not already logged in)
cf login -a api.YOUR-CF-DOMAIN.com

# Target your org and space
cf target -o YOUR-ORG -s YOUR-SPACE

# Push the application
cf push

# Wait for deployment to complete
# The postinstall script will download the AWS signing helper binary
```

---

## Step 9: Test the Application

```bash
# Get the application URL
export APP_URL=$(cf app cf-iam-anywhere-s3 | grep routes | awk '{print $2}')

echo "Application URL: https://${APP_URL}"

# Test health endpoint
curl https://${APP_URL}/health

# Test configuration info
curl https://${APP_URL}/info

# Test S3 list (should show empty bucket or existing objects)
curl https://${APP_URL}/test-s3

# Test S3 upload
curl -X POST https://${APP_URL}/upload

# Verify the uploaded file in S3
aws s3 ls s3://${S3_BUCKET_NAME}/ --region ${AWS_REGION}

# Test S3 list again (should now show the uploaded file)
curl https://${APP_URL}/test-s3
```

---

## Step 10: Verify Logs

```bash
# View recent logs
cf logs cf-iam-anywhere-s3 --recent

# Stream logs in real-time (in a separate terminal)
cf logs cf-iam-anywhere-s3

# SSH into the container to inspect certificates
cf ssh cf-iam-anywhere-s3

# Inside the container:
ls -la $CF_INSTANCE_CERT
ls -la $CF_INSTANCE_KEY
cat $CF_INSTANCE_CERT
exit
```

---

## Troubleshooting

### Issue: "Trust anchor validation failed"

**Cause**: The CA certificate doesn't match the one Tanzu CF uses to sign instance certificates.

**Solution**:
1. Verify you have the correct CA certificate from your platform operator
2. Check the certificate is in PEM format
3. Ensure there are no extra spaces or line breaks
4. Try extracting the certificate chain from a running CF app (see Step 1)

### Issue: "Access Denied" when accessing S3

**Cause**: IAM role permissions are incorrect or credentials aren't being obtained.

**Solution**:
```bash
# Check the app logs for credential errors
cf logs cf-iam-anywhere-s3 --recent | grep -i error

# Verify the role has the correct S3 permissions
aws iam get-role-policy \
  --role-name ${ROLE_NAME} \
  --policy-name S3BucketAccess

# Test credentials manually (from your local machine)
# This requires the aws_signing_helper binary and CF certificates
```

### Issue: "Certificate not found" error

**Cause**: App is not running on Cloud Foundry or instance identity is not enabled.

**Solution**:
1. Verify the app is running on Tanzu CF (not locally)
2. Check with platform operator that instance identity is enabled
3. SSH into the app and verify environment variables:
```bash
cf ssh cf-iam-anywhere-s3
env | grep CF_INSTANCE
```

### Issue: "AWS signing helper not found"

**Cause**: Download script failed during `npm install`.

**Solution**:
```bash
# Check build logs
cf logs cf-iam-anywhere-s3 --recent | grep -i "signing helper"

# SSH into the app and manually run the download script
cf ssh cf-iam-anywhere-s3
cd app
./download-helper.sh
```

---

## Summary

You've successfully:
1. ✅ Obtained Tanzu CF CA certificate
2. ✅ Created S3 bucket
3. ✅ Created IAM role with S3 permissions
4. ✅ Created IAM Roles Anywhere trust anchor
5. ✅ Created IAM Roles Anywhere profile
6. ✅ Updated application configuration
7. ✅ Deployed to Tanzu Cloud Foundry
8. ✅ Tested S3 access using CF instance identity

Your Tanzu CF application can now securely access AWS S3 using temporary credentials obtained via IAM Roles Anywhere, with no long-term AWS credentials stored anywhere!

---

## Reference Commands (Quick Copy)

Save these for future reference:

```bash
# Display all ARNs
echo "Role ARN:           ${ROLE_ARN}"
echo "Trust Anchor ARN:   ${TRUST_ANCHOR_ARN}"
echo "Profile ARN:        ${PROFILE_ARN}"
echo "S3 Bucket:          ${S3_BUCKET_NAME}"
echo "Region:             ${AWS_REGION}"

# Re-deploy after code changes
cf push

# View logs
cf logs cf-iam-anywhere-s3 --recent

# Restart app
cf restart cf-iam-anywhere-s3

# Scale app
cf scale cf-iam-anywhere-s3 -i 2

# Delete app
cf delete cf-iam-anywhere-s3

# Clean up AWS resources
aws s3 rb s3://${S3_BUCKET_NAME} --force
aws rolesanywhere delete-profile --profile-id $(echo ${PROFILE_ARN} | awk -F'/' '{print $NF}')
aws rolesanywhere delete-trust-anchor --trust-anchor-id $(echo ${TRUST_ANCHOR_ARN} | awk -F'/' '{print $NF}')
aws iam delete-role-policy --role-name ${ROLE_NAME} --policy-name S3BucketAccess
aws iam delete-role --role-name ${ROLE_NAME}
```
