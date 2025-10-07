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