#!/bin/bash
set -e

# AWS IAM Roles Anywhere Credential Helper Download Script
# This script downloads the appropriate binary for the platform

HELPER_VERSION="1.7.1"
BASE_URL="https://rolesanywhere.amazonaws.com/releases/${HELPER_VERSION}"

# Detect platform and architecture
OS=$(uname -s | tr '[:upper:]' '[:lower:]')
ARCH=$(uname -m)

# Map OS names and construct download URL
case "${OS}" in
  linux)
    BINARY_NAME="aws_signing_helper"
    case "${ARCH}" in
      x86_64)
        DOWNLOAD_URL="${BASE_URL}/X86_64/Linux/Amzn2023/aws_signing_helper"
        ;;
      aarch64)
        DOWNLOAD_URL="${BASE_URL}/Aarch64/Linux/Amzn2023/aws_signing_helper"
        ;;
      *)
        echo "Unsupported architecture for Linux: ${ARCH}"
        exit 1
        ;;
    esac
    ;;
  darwin)
    BINARY_NAME="aws_signing_helper"
    case "${ARCH}" in
      x86_64)
        DOWNLOAD_URL="${BASE_URL}/X86_64/Darwin/aws_signing_helper"
        ;;
      arm64)
        DOWNLOAD_URL="${BASE_URL}/Aarch64/Darwin/aws_signing_helper"
        ;;
      *)
        echo "Unsupported architecture for macOS: ${ARCH}"
        exit 1
        ;;
    esac
    ;;
  *)
    echo "Unsupported OS: ${OS}"
    exit 1
    ;;
esac

# Download the binary if it doesn't exist
if [ ! -f "${BINARY_NAME}" ]; then
  echo "Downloading AWS signing helper for ${OS}/${ARCH}..."
  echo "URL: ${DOWNLOAD_URL}"

  curl -f -L -o "${BINARY_NAME}" "${DOWNLOAD_URL}"

  chmod +x "${BINARY_NAME}"

  echo "AWS signing helper downloaded successfully"
else
  echo "AWS signing helper already exists, skipping download"
fi

# Verify the binary is executable
if [ -x "${BINARY_NAME}" ]; then
  echo "Binary is executable and ready to use"
else
  echo "Error: Binary is not executable"
  exit 1
fi
