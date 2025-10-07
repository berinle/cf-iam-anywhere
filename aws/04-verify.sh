ACCOUNT_ID="ACCOUNT_ID"
S3_BUCKET_NAME="S3_BUCKET_NAME"

ROLE_NAME="TanzuCF-IAMRolesAnywhere-S3Access"
ROLE_ARN="arn:aws:iam::${ACCOUNT_ID}:role/TanzuCF-IAMRolesAnywhere-S3Access"
TRUST_ANCHOR_ARN="arn:aws:rolesanywhere:us-east-1:${ACCOUNT_ID}:trust-anchor/a4a087e6-5d35-4c89-90f7-6274f841be0f"
PROFILE_ARN="arn:aws:rolesanywhere:us-east-1:${ACCOUNT_ID}:profile/5371bf44-b487-4f2a-af14-f8c63caa816d"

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