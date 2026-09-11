package com.example.cfrolesanywhere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

import org.junit.jupiter.api.Test;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.rolesanywhere.plugin.X509Identity;

/**
 * Exercises the provider against fixtures shaped like what Diego writes into a
 * CF container: a leaf + intermediate CA PEM bundle and a PKCS#1 RSA key.
 * The fixtures under src/test/resources/fixtures are throwaway, test-only keys.
 */
class CfInstanceIdentityProviderTest {

    private static final Path FIXTURES = Paths.get("src/test/resources/fixtures");

    @Test
    void resolvesLeafChainAndPkcs1KeyLikeCloudFoundryWrites() throws Exception {
        X509Identity identity = new CfInstanceIdentityProvider(
                FIXTURES.resolve("instance.crt"), FIXTURES.resolve("instance.key")).resolve();

        assertTrue(identity.certificate().getSubjectX500Principal().getName().contains("CN=44444444-4444-4444-4444-444444444444"),
                "leaf must be the first certificate in the bundle");
        assertEquals(1, identity.certificateChain().size(), "intermediate CA should be passed as chain");
        assertTrue(identity.certificateChain().get(0).getSubjectX500Principal().getName()
                .contains("Test Diego Instance Identity Intermediate CA"));

        RSAPrivateKey privateKey = assertInstanceOf(RSAPrivateKey.class, identity.privateKey());
        RSAPublicKey publicKey = (RSAPublicKey) identity.certificate().getPublicKey();
        assertEquals(publicKey.getModulus(), privateKey.getModulus(), "key must match the leaf certificate");

        // Prove the converted key is actually usable for signing, which is what CreateSession needs.
        byte[] payload = "roles anywhere".getBytes();
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(privateKey);
        signer.update(payload);
        byte[] signature = signer.sign();

        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(publicKey);
        verifier.update(payload);
        assertTrue(verifier.verify(signature));
    }

    @Test
    void alsoAcceptsPkcs8Keys() {
        X509Identity identity = new CfInstanceIdentityProvider(
                FIXTURES.resolve("instance.crt"), FIXTURES.resolve("instance-pkcs8.key")).resolve();

        RSAPrivateKey privateKey = assertInstanceOf(RSAPrivateKey.class, identity.privateKey());
        assertEquals(((RSAPublicKey) identity.certificate().getPublicKey()).getModulus(), privateKey.getModulus());
    }

    @Test
    void missingFilesSurfaceAsSdkClientException() {
        CfInstanceIdentityProvider provider = new CfInstanceIdentityProvider(
                FIXTURES.resolve("does-not-exist.crt"), FIXTURES.resolve("instance.key"));
        assertThrows(SdkClientException.class, provider::resolve);
    }
}
