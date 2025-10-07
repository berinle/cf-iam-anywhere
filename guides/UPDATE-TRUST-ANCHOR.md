# Fix Trust Anchor Issue

The 403 error occurs because your trust anchor was created with an incorrect CA certificate. You need to update it with the correct CA certificate extracted from your running CF app.

## The Certificate You Need

The file `cf-intermediate-ca.pem` contains the **Diego Instance Identity Intermediate CA** certificate that signs your CF instance certificates.

This is the certificate you need to use in your IAM Roles Anywhere Trust Anchor.

## Update Trust Anchor - Option 1: AWS Console

1. Go to **IAM** → **Roles Anywhere** → **Trust anchors**
2. Find your trust anchor: `TanzuCF-CA`
3. Click on it
4. You cannot edit an existing trust anchor, so you need to:

   **Delete and recreate:**
   - Click **Delete** on the existing trust anchor
   - Click **Create trust anchor**
   - Name: `TanzuCF-CA`
   - Source: **External certificate bundle**
   - Paste the contents of `cf-intermediate-ca.pem`
   - Click **Create**
   - **Note the new Trust Anchor ARN** (it will be different)

## Update Trust Anchor - Option 2: AWS CLI

```bash
# Get your current trust anchor ID
TRUST_ANCHOR_ID=$(echo "arn:aws:rolesanywhere:us-east-1:427161081583:trust-anchor/a4a087e6-5d35-4c89-90f7-6274f841be0f" | awk -F'/' '{print $NF}')

# Delete the old trust anchor
aws rolesanywhere delete-trust-anchor \
  --trust-anchor-id ${TRUST_ANCHOR_ID} \
  --region us-east-1

# Create new trust anchor with correct certificate
aws rolesanywhere create-trust-anchor \
  --name TanzuCF-CA \
  --source sourceType=CERTIFICATE_BUNDLE,sourceData={x509CertificateData="$(cat cf-intermediate-ca.pem)"} \
  --enabled \
  --region us-east-1

# Get the new trust anchor ARN
NEW_TRUST_ANCHOR_ARN=$(aws rolesanywhere list-trust-anchors \
  --query "trustAnchors[?name=='TanzuCF-CA'].trustAnchorArn" \
  --output text \
  --region us-east-1)

echo "New Trust Anchor ARN: ${NEW_TRUST_ANCHOR_ARN}"
```

## Update CF App Environment Variable

After creating the new trust anchor, update your CF app with the new ARN:

```bash
# Set the new trust anchor ARN
cf set-env cf-iam-anywhere-s3 IAM_TRUST_ANCHOR_ARN "NEW_ARN_HERE"

# Restage the app
cf restage cf-iam-anywhere-s3
```

Or update `manifest.yml` and redeploy:

```yaml
env:
  IAM_TRUST_ANCHOR_ARN: "arn:aws:rolesanywhere:us-east-1:427161081583:trust-anchor/NEW_ID_HERE"
```

Then:
```bash
cf push
```

## Test Again

```bash
# Get app URL
APP_URL=$(cf app cf-iam-anywhere-s3 | grep routes | awk '{print $2}')

# Test S3 access
curl https://${APP_URL}/test-s3

# Should now work!
```

## Why This Works

The certificate chain is:
```
Root CA: "Diego Instance Identity Root CA"
  └─> Intermediate CA: "Diego Instance Identity Intermediate CA" ← THIS ONE
        └─> Instance Certificate (your app)
```

IAM Roles Anywhere validates the instance certificate against the Intermediate CA certificate in the trust anchor. Since Tanzu CF signs instance certificates with the Intermediate CA (not the Root CA), you need to use the Intermediate CA certificate in your trust anchor.
