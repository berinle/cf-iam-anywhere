package com.example.cfrolesanywhere;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration bound from application.properties, which in turn maps the same
 * environment variables the Node.js sample uses (CF_INSTANCE_CERT, IAM_ROLE_ARN, ...).
 */
public final class AppProperties {

    private AppProperties() {
    }

    /** Paths to the Cloud Foundry instance identity certificate and key. */
    @ConfigurationProperties(prefix = "cf")
    public record CloudFoundry(String instanceCert, String instanceKey) {
    }

    /** IAM Roles Anywhere ARNs. */
    @ConfigurationProperties(prefix = "iam")
    public record Iam(String roleArn, String trustAnchorArn, String profileArn) {
    }

    /** Target S3 bucket and region. */
    @ConfigurationProperties(prefix = "s3")
    public record S3(String bucketName, String region) {
    }
}
