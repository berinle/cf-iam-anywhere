# Diagnosis: IAM Roles Anywhere 403 Error

## Current Situation

- Trust Anchor: Created with Diego Instance Identity Intermediate CA ✓
- Instance Certificate: Issued by Diego Instance Identity Intermediate CA ✓
- Error: "Unable to assume role" - 403 AccessDeniedException

## Likely Causes

### 1. IAM Role Trust Policy Has Restrictive Conditions

The trust policy might have conditions that prevent the certificate from being accepted.

**Check your current trust policy:**

```bash
aws iam get-role \
  --role-name TanzuCF-IAMRolesAnywhere-S3Access \
  --query 'Role.AssumeRolePolicyDocument' \
  --output json
```

**The trust policy should look like this (SIMPLE VERSION - no conditions):**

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

**If your trust policy has additional Condition blocks, they might be blocking the certificate.**

Common problematic conditions:
- `aws:SourceArn` - If this is set, it must match exactly
- `StringEquals` conditions on certificate fields
- `aws:PrincipalOrgID` restrictions

### 2. Profile Not Linked to Trust Anchor

**Verify the profile is properly configured:**

```bash
aws rolesanywhere get-profile \
  --profile-id 5371bf44-b487-4f2a-af14-f8c63caa816d \
  --region us-east-1
```

Check that:
- The profile is **enabled**
- The profile lists the correct role ARN
- Duration is appropriate (e.g., 3600 seconds)

### 3. Trust Anchor Not Properly Configured

**Verify trust anchor status:**

```bash
aws rolesanywhere get-trust-anchor \
  --trust-anchor-id a4a087e6-5d35-4c89-90f7-6274f841be0f \
  --region us-east-1
```

Check that:
- Trust anchor is **enabled**
- Certificate data is correct

### 4. Certificate Chain Issue

IAM Roles Anywhere might need the full certificate bundle (Intermediate CA + Root CA).

**Try creating a bundle:**

We need to get the Root CA certificate. Ask your Tanzu platform operator for:
- **Diego Instance Identity Root CA** certificate

Or try to find it in the CF deployment:

```bash
# SSH into CF app and search for CA files
cf ssh cf-iam-anywhere-s3

# Look for CA certificates
find /etc -name "*.crt" -o -name "*.pem" 2>/dev/null | grep -i ca
find /var -name "*.crt" -o -name "*.pem" 2>/dev/null | grep -i ca

# Check common locations
ls -la /etc/ssl/certs/
ls -la /etc/cf-assets/
```

## Solutions to Try

### Solution 1: Simplify Trust Policy (Most Likely Fix)

Update your IAM role trust policy to remove any conditions:

```bash
# Create simplified trust policy file
cat > trust-policy-simple.json <<'EOF'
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
EOF

# Update the trust policy
aws iam update-assume-role-policy \
  --role-name TanzuCF-IAMRolesAnywhere-S3Access \
  --policy-document file://trust-policy-simple.json

# Test again
curl https://YOUR-APP-URL/test-s3
```

### Solution 2: Add Certificate Subject Conditions (If you want more security)

If you want to restrict which certificates can assume the role, add conditions based on the certificate Subject:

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
        "StringLike": {
          "aws:PrincipalTag/x509Subject/OU": "*organization:2ea2aead-7f6c-4eae-bcfe-dbae64586cfe*"
        }
      }
    }
  ]
}
```

This restricts to certificates from your specific CF organization.

### Solution 3: Enable CloudTrail Logging

Enable CloudTrail to see detailed error messages:

```bash
# Check CloudTrail logs for RolesAnywhere CreateSession API calls
aws cloudtrail lookup-events \
  --lookup-attributes AttributeKey=EventName,AttributeValue=CreateSession \
  --region us-east-1 \
  --max-results 5
```

This will show you exactly why the assume role is failing.

### Solution 4: Test with AWS Signing Helper Locally

If you have AWS credentials configured locally, test the signing helper manually:

```bash
# Download the certificate from CF
cf ssh cf-iam-anywhere-s3 -c "cat \$CF_INSTANCE_CERT" > instance.crt
cf ssh cf-iam-anywhere-s3 -c "cat \$CF_INSTANCE_KEY" > instance.key

# Test credential generation
./aws_signing_helper credential-process \
  --certificate instance.crt \
  --private-key instance.key \
  --role-arn arn:aws:iam::427161081583:role/TanzuCF-IAMRolesAnywhere-S3Access \
  --trust-anchor-arn arn:aws:rolesanywhere:us-east-1:427161081583:trust-anchor/a4a087e6-5d35-4c89-90f7-6274f841be0f \
  --profile-arn arn:aws:rolesanywhere:us-east-1:427161081583:profile/5371bf44-b487-4f2a-af14-f8c63caa816d

# Clean up
rm instance.crt instance.key
```

## Most Likely Fix

**The issue is almost certainly in the IAM role trust policy having conditions that block the certificate.**

Run this to fix:

```bash
# 1. Create simple trust policy without conditions
cat > trust-policy-simple.json <<'EOF'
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
EOF

# 2. Update the role
aws iam update-assume-role-policy \
  --role-name TanzuCF-IAMRolesAnywhere-S3Access \
  --policy-document file://trust-policy-simple.json

# 3. Wait a few seconds for policy to propagate
sleep 5

# 4. Restart your CF app to test
cf restart cf-iam-anywhere-s3

# 5. Test
curl https://$(cf app cf-iam-anywhere-s3 | grep routes | awk '{print $2}')/test-s3
```

If this works, you can then add back conditions one at a time to narrow down which one was causing the issue.
