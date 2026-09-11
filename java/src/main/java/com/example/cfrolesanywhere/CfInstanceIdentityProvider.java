package com.example.cfrolesanywhere;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.rolesanywhere.plugin.X509Identity;
import software.amazon.rolesanywhere.plugin.X509IdentityProvider;

/**
 * An {@link X509IdentityProvider} for Cloud Foundry instance identity credentials.
 *
 * <p>Cloud Foundry (Diego) writes two files into every app container and rotates
 * them periodically:
 * <ul>
 *   <li>{@code $CF_INSTANCE_CERT}: the instance's leaf certificate followed by the
 *       issuing "Diego Instance Identity Intermediate CA" certificate, both PEM.</li>
 *   <li>{@code $CF_INSTANCE_KEY}: the RSA private key in <em>PKCS#1</em> form
 *       ({@code -----BEGIN RSA PRIVATE KEY-----}).</li>
 * </ul>
 *
 * <p>The plugin's built-in {@code X509IdentityProvider.fromFiles(...)} expects a
 * PKCS#8 key and reads only the first certificate, so this provider does the two
 * CF-specific adaptations itself: it wraps the PKCS#1 key in a PKCS#8 envelope
 * (pure JDK, no BouncyCastle) and passes the intermediate certificate along as
 * the chain. Files are re-read on every credential refresh, so on-disk rotation
 * is picked up without a restart.
 */
public final class CfInstanceIdentityProvider implements X509IdentityProvider {

    private static final Pattern PEM_BLOCK = Pattern.compile(
            "-----BEGIN ([A-Z0-9 ]+)-----\\s*([A-Za-z0-9+/=\\s]+?)\\s*-----END \\1-----");

    /** DER: AlgorithmIdentifier { rsaEncryption OID 1.2.840.113549.1.1.1, NULL }. */
    private static final byte[] RSA_ALGORITHM_IDENTIFIER = {
        0x30, 0x0d, 0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d,
        0x01, 0x01, 0x01, 0x05, 0x00
    };

    /** DER: INTEGER 0 (PrivateKeyInfo version). */
    private static final byte[] PKCS8_VERSION = {0x02, 0x01, 0x00};

    private final Path certificatePath;
    private final Path privateKeyPath;

    public CfInstanceIdentityProvider(Path certificatePath, Path privateKeyPath) {
        this.certificatePath = Objects.requireNonNull(certificatePath, "certificatePath");
        this.privateKeyPath = Objects.requireNonNull(privateKeyPath, "privateKeyPath");
    }

    @Override
    public X509Identity resolve() {
        try {
            List<X509Certificate> certificates = readCertificates(certificatePath);
            X509Certificate leaf = certificates.get(0);
            List<X509Certificate> chain = certificates.subList(1, certificates.size());
            PrivateKey key = readPrivateKey(privateKeyPath, leaf.getPublicKey().getAlgorithm());
            // Plugin-owned identity: the key is materialized fresh on every refresh,
            // so the plugin may destroy it after signing.
            return X509Identity.create(leaf, key, chain);
        } catch (IOException | GeneralSecurityException e) {
            throw SdkClientException.create(
                    "Failed to load Cloud Foundry instance identity from " + certificatePath
                            + " and " + privateKeyPath, e);
        }
    }

    static List<X509Certificate> readCertificates(Path path) throws IOException, GeneralSecurityException {
        byte[] pem = Files.readAllBytes(path);
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        List<X509Certificate> result = new ArrayList<>();
        for (Certificate certificate : factory.generateCertificates(new ByteArrayInputStream(pem))) {
            result.add((X509Certificate) certificate);
        }
        if (result.isEmpty()) {
            throw new GeneralSecurityException("No certificates found in " + path);
        }
        return result;
    }

    static PrivateKey readPrivateKey(Path path, String keyAlgorithm) throws IOException, GeneralSecurityException {
        String pem = Files.readString(path, StandardCharsets.UTF_8);
        Matcher matcher = PEM_BLOCK.matcher(pem);
        if (!matcher.find()) {
            throw new GeneralSecurityException("No PEM block found in " + path);
        }
        String blockType = matcher.group(1);
        byte[] der = Base64.getMimeDecoder().decode(matcher.group(2));

        byte[] pkcs8 = switch (blockType) {
            case "PRIVATE KEY" -> der;                       // already PKCS#8
            case "RSA PRIVATE KEY" -> pkcs1ToPkcs8(der);     // what Diego writes
            default -> throw new GeneralSecurityException(
                    "Unsupported private key PEM type '" + blockType + "' in " + path);
        };

        return KeyFactory.getInstance(keyAlgorithm).generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
    }

    /**
     * Wraps a PKCS#1 {@code RSAPrivateKey} DER blob in a PKCS#8 {@code PrivateKeyInfo}:
     * <pre>
     * PrivateKeyInfo ::= SEQUENCE {
     *   version             INTEGER (0),
     *   privateKeyAlgorithm AlgorithmIdentifier (rsaEncryption, NULL),
     *   privateKey          OCTET STRING (the PKCS#1 bytes)
     * }
     * </pre>
     */
    static byte[] pkcs1ToPkcs8(byte[] pkcs1) {
        byte[] octetString = tlv((byte) 0x04, pkcs1);
        byte[] body = concat(PKCS8_VERSION, RSA_ALGORITHM_IDENTIFIER, octetString);
        return tlv((byte) 0x30, body);
    }

    private static byte[] tlv(byte tag, byte[] value) {
        return concat(new byte[] {tag}, derLength(value.length), value);
    }

    private static byte[] derLength(int length) {
        if (length < 0x80) {
            return new byte[] {(byte) length};
        }
        if (length < 0x100) {
            return new byte[] {(byte) 0x81, (byte) length};
        }
        if (length < 0x10000) {
            return new byte[] {(byte) 0x82, (byte) (length >> 8), (byte) length};
        }
        return new byte[] {(byte) 0x83, (byte) (length >> 16), (byte) (length >> 8), (byte) length};
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] part : parts) {
            total += part.length;
        }
        byte[] out = new byte[total];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, out, offset, part.length);
            offset += part.length;
        }
        return out;
    }
}
