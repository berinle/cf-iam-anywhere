#export 
ROLE_ARN="arn:aws:iam::ACCOUNT_ID:role/TanzuCF-IAMRolesAnywhere-S3Access"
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