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