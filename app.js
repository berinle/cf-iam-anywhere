const express = require('express');
const { S3Client, ListObjectsV2Command, PutObjectCommand } = require('@aws-sdk/client-s3');
const { execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const app = express();
const PORT = process.env.PORT || 8080;

// Required environment variables
const REQUIRED_ENV_VARS = [
  'CF_INSTANCE_CERT',
  'CF_INSTANCE_KEY',
  'IAM_ROLE_ARN',
  'IAM_TRUST_ANCHOR_ARN',
  'IAM_PROFILE_ARN',
  'S3_BUCKET_NAME'
];

// Validate required environment variables
function validateEnvironment() {
  const missing = REQUIRED_ENV_VARS.filter(v => !process.env[v]);
  if (missing.length > 0) {
    throw new Error(`Missing required environment variables: ${missing.join(', ')}`);
  }
}

// Credentials provider for the AWS SDK.
//
// Runs the AWS signing helper, which reads the *current* CF instance certificate
// and private key (CF rotates them on disk) and calls the IAM Roles Anywhere
// CreateSession API. Because the returned object carries an `expiration`, the
// SDK memoizes it and only calls this function again when the credentials are
// within 5 minutes of expiring. The helper therefore runs about once an hour
// per app instance instead of once per request.
async function getTemporaryCredentials() {
  const certPath = process.env.CF_INSTANCE_CERT;
  const keyPath = process.env.CF_INSTANCE_KEY;
  const roleArn = process.env.IAM_ROLE_ARN;
  const trustAnchorArn = process.env.IAM_TRUST_ANCHOR_ARN;
  const profileArn = process.env.IAM_PROFILE_ARN;

  // Verify certificate and key files exist
  if (!fs.existsSync(certPath)) {
    throw new Error(`Certificate file not found at: ${certPath}`);
  }
  if (!fs.existsSync(keyPath)) {
    throw new Error(`Private key file not found at: ${keyPath}`);
  }

  const helperPath = path.join(__dirname, 'aws_signing_helper');

  if (!fs.existsSync(helperPath)) {
    throw new Error('AWS signing helper not found. Run download-helper.sh first.');
  }

  const args = [
    'credential-process',
    '--certificate', certPath,
    '--private-key', keyPath,
    '--role-arn', roleArn,
    '--trust-anchor-arn', trustAnchorArn,
    '--profile-arn', profileArn
  ];

  let output;
  try {
    output = execFileSync(helperPath, args, { encoding: 'utf-8' });
  } catch (error) {
    throw new Error(`Failed to obtain credentials: ${error.message}`);
  }

  const credentials = JSON.parse(output);
  console.log(`Obtained temporary AWS credentials, valid until ${credentials.Expiration}`);

  return {
    accessKeyId: credentials.AccessKeyId,
    secretAccessKey: credentials.SecretAccessKey,
    sessionToken: credentials.SessionToken,
    expiration: new Date(credentials.Expiration)
  };
}

// One S3 client for the life of the process. Credentials are resolved lazily on
// the first request and refreshed automatically by the SDK (see above).
const s3Client = new S3Client({
  region: process.env.AWS_REGION || 'us-east-1',
  credentials: getTemporaryCredentials
});

// Map failures to meaningful HTTP status codes instead of a blanket 500:
//  - S3 answered with an error (400/403/404/...): pass its status and code through
//  - no S3 call was made because credentials could not be obtained: 502
//  - anything else: 500
function sendError(res, error) {
  const s3Status = error.$metadata?.httpStatusCode;
  if (s3Status) {
    return res.status(s3Status).json({
      success: false,
      source: 's3',
      code: error.name,
      error: error.message
    });
  }
  const isCredentialError = error.message.startsWith('Failed to obtain credentials')
    || error.message.includes('not found at:')
    || error.message.includes('AWS signing helper not found');
  res.status(isCredentialError ? 502 : 500).json({
    success: false,
    source: isCredentialError ? 'credentials' : undefined,
    error: error.message
  });
}

// Health check endpoint
app.get('/health', (req, res) => {
  res.json({
    status: 'healthy',
    timestamp: new Date().toISOString(),
    cfInstance: process.env.CF_INSTANCE_GUID || 'not-in-cf'
  });
});

// Test S3 access - list objects in bucket
app.get('/test-s3', async (req, res) => {
  try {
    const bucketName = req.query.bucket || process.env.S3_BUCKET_NAME;

    const command = new ListObjectsV2Command({
      Bucket: bucketName,
      MaxKeys: 10
    });

    const response = await s3Client.send(command);

    res.json({
      success: true,
      bucket: bucketName,
      objectCount: response.KeyCount || 0,
      objects: response.Contents?.map(obj => ({
        key: obj.Key,
        size: obj.Size,
        lastModified: obj.LastModified
      })) || []
    });
  } catch (error) {
    sendError(res, error);
  }
});

// Upload test file to S3
app.post('/upload', async (req, res) => {
  try {
    const bucketName = process.env.S3_BUCKET_NAME;
    const timestamp = new Date().toISOString();
    const key = `test-${timestamp}.txt`;
    const content = `Test file created at ${timestamp} from CF instance ${process.env.CF_INSTANCE_GUID || 'unknown'}`;

    const command = new PutObjectCommand({
      Bucket: bucketName,
      Key: key,
      Body: content,
      ContentType: 'text/plain'
    });

    await s3Client.send(command);

    res.json({
      success: true,
      bucket: bucketName,
      key: key,
      message: 'File uploaded successfully'
    });
  } catch (error) {
    sendError(res, error);
  }
});

// Info endpoint - show configuration (without sensitive data)
app.get('/info', (req, res) => {
  res.json({
    cfInstance: {
      guid: process.env.CF_INSTANCE_GUID || 'not-in-cf',
      index: process.env.CF_INSTANCE_INDEX || 'not-in-cf',
      certPath: process.env.CF_INSTANCE_CERT,
      keyPath: process.env.CF_INSTANCE_KEY
    },
    iamRolesAnywhere: {
      roleArn: process.env.IAM_ROLE_ARN,
      trustAnchorArn: process.env.IAM_TRUST_ANCHOR_ARN,
      profileArn: process.env.IAM_PROFILE_ARN
    },
    s3: {
      bucket: process.env.S3_BUCKET_NAME,
      region: process.env.AWS_REGION || 'us-east-1'
    }
  });
});

// Start server
try {
  validateEnvironment();
  app.listen(PORT, () => {
    console.log(`Server running on port ${PORT}`);
    console.log('Environment validated successfully');
    console.log(`S3 Bucket: ${process.env.S3_BUCKET_NAME}`);
  });
} catch (error) {
  console.error('Startup error:', error.message);
  process.exit(1);
}
