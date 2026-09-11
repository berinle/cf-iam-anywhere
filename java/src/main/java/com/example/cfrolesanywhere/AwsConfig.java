package com.example.cfrolesanywhere;

import java.nio.file.Paths;
import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.rolesanywhere.plugin.RolesAnywhereCredentialsProvider;

/**
 * Wires IAM Roles Anywhere credentials into an S3 client.
 *
 * <p>This is the whole integration: no credential helper binary, no subprocess,
 * no manual refresh. The provider calls CreateSession with the CF instance
 * certificate, caches the temporary credentials, and refreshes them about five
 * minutes before they expire.
 *
 * <p>The library also offers {@code RolesAnywherePlugin} for {@code addPlugin(...)}.
 * We deliberately set the provider explicitly instead: the plugin chains itself
 * <em>after</em> whatever provider the client builder already holds, which is the
 * SDK default chain. Inside a Cloud Foundry container that chain would probe env
 * vars, profile files, and the EC2 metadata endpoint (unroutable there) on every
 * refresh before reaching Roles Anywhere. Setting the provider directly makes
 * Roles Anywhere the only source.
 */
@Configuration
public class AwsConfig {

    @Bean
    public RolesAnywhereCredentialsProvider rolesAnywhereCredentialsProvider(
            AppProperties.CloudFoundry cf, AppProperties.Iam iam) {
        return RolesAnywhereCredentialsProvider.builder()
                .identityProvider(new CfInstanceIdentityProvider(
                        Paths.get(cf.instanceCert()),
                        Paths.get(cf.instanceKey())))
                .trustAnchorArn(iam.trustAnchorArn())
                .profileArn(iam.profileArn())
                .roleArn(iam.roleArn())
                // No .roleSessionName(): a Roles Anywhere profile rejects custom session
                // names unless acceptRoleSessionName is enabled ("Not authorized to set
                // roleSessionName"). The credential helper never sets one either.
                // Default is 5 minutes: after a failed CreateSession every request would
                // fail with "Refresh throttled" for that long, even once the AWS-side
                // config is fixed. 30s (the library minimum) keeps the demo responsive.
                .minRefreshInterval(Duration.ofSeconds(30))
                .build();
    }

    @Bean
    public S3Client s3Client(RolesAnywhereCredentialsProvider credentialsProvider, AppProperties.S3 s3) {
        return S3Client.builder()
                .region(Region.of(s3.region()))
                .credentialsProvider(credentialsProvider)
                .build();
    }
}
