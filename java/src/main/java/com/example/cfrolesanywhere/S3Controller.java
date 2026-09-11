package com.example.cfrolesanywhere;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** Same endpoints as the Node.js sample so the two can be tested identically. */
@RestController
public class S3Controller {

    private final S3Client s3;
    private final AppProperties.CloudFoundry cf;
    private final AppProperties.Iam iam;
    private final AppProperties.S3 s3Props;

    public S3Controller(S3Client s3, AppProperties.CloudFoundry cf, AppProperties.Iam iam, AppProperties.S3 s3Props) {
        this.s3 = s3;
        this.cf = cf;
        this.iam = iam;
        this.s3Props = s3Props;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of(
                "status", "healthy",
                "timestamp", Instant.now().toString(),
                "cfInstance", env("CF_INSTANCE_GUID", "not-in-cf"));
    }

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cfInstance", Map.of(
                "guid", env("CF_INSTANCE_GUID", "not-in-cf"),
                "index", env("CF_INSTANCE_INDEX", "not-in-cf"),
                "certPath", cf.instanceCert(),
                "keyPath", cf.instanceKey()));
        body.put("iamRolesAnywhere", Map.of(
                "roleArn", iam.roleArn(),
                "trustAnchorArn", iam.trustAnchorArn(),
                "profileArn", iam.profileArn()));
        body.put("s3", Map.of(
                "bucket", s3Props.bucketName(),
                "region", s3Props.region()));
        body.put("credentialSource", "IAM Roles Anywhere plugin for AWS SDK for Java v2 (in-process)");
        return body;
    }

    @GetMapping("/test-s3")
    public Map<String, Object> listObjects(@RequestParam(name = "bucket", required = false) String bucket) {
        String bucketName = bucket != null && !bucket.isBlank() ? bucket : s3Props.bucketName();

        ListObjectsV2Response response = s3.listObjectsV2(ListObjectsV2Request.builder()
                .bucket(bucketName)
                .maxKeys(10)
                .build());

        List<Map<String, Object>> objects = response.contents().stream()
                .<Map<String, Object>>map(o -> Map.of(
                        "key", o.key(),
                        "size", o.size(),
                        "lastModified", o.lastModified().toString()))
                .toList();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", true);
        body.put("bucket", bucketName);
        body.put("objectCount", response.keyCount() == null ? 0 : response.keyCount());
        body.put("objects", objects);
        return body;
    }

    @PostMapping("/upload")
    public Map<String, Object> upload() {
        String bucketName = s3Props.bucketName();
        String timestamp = Instant.now().toString();
        String key = "test-" + timestamp + ".txt";
        String content = "Test file created at " + timestamp + " from CF instance "
                + env("CF_INSTANCE_GUID", "unknown") + " (Java)";

        s3.putObject(PutObjectRequest.builder()
                        .bucket(bucketName)
                        .key(key)
                        .contentType("text/plain")
                        .build(),
                RequestBody.fromString(content));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", true);
        body.put("bucket", bucketName);
        body.put("key", key);
        body.put("message", "File uploaded successfully");
        return body;
    }

    /** S3 answered with an error: pass its status (400, 403, 404, ...) and error code through. */
    @ExceptionHandler(S3Exception.class)
    public ResponseEntity<Map<String, Object>> onS3Error(S3Exception e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("source", "s3");
        body.put("code", e.awsErrorDetails() != null ? e.awsErrorDetails().errorCode() : null);
        body.put("error", e.awsErrorDetails() != null ? e.awsErrorDetails().errorMessage() : e.getMessage());
        return ResponseEntity.status(e.statusCode()).body(body);
    }

    /**
     * No S3 call was made: the SDK could not obtain credentials (IAM Roles Anywhere
     * refused the certificate, files missing, refresh throttled, network). The app is
     * the one failing to authenticate upstream, so report it as a bad gateway.
     */
    @ExceptionHandler(SdkClientException.class)
    public ResponseEntity<Map<String, Object>> onCredentialError(SdkClientException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("success", false, "source", "credentials", "error", String.valueOf(e.getMessage())));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> onError(Exception e) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("success", false, "error", String.valueOf(e.getMessage())));
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
