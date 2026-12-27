package ua.obs.corporate.support;

import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Comparator;
import java.util.Date;
import java.util.stream.Stream;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.*;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.util.io.pem.PemObject;

public final class TestPki implements AutoCloseable {
    final Path directory = Files.createTempDirectory("corporate-test-pki-");
    public final Path authority = directory.resolve("authority.pem");
    final X500Name issuer = new X500Name("CN=Corporate integration test authority");
    final KeyPair authorityKey = generateKeyPair();
    public final TestCredentials writer, reader, stranger;

    public TestPki() throws Exception {
        JcaX509v3CertificateBuilder ca = certificateBuilder(issuer, authorityKey);
        ca.addExtension(Extension.basicConstraints, true, new BasicConstraints(true));
        ca.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.keyCertSign));
        savePem(authority, ca.build(signer()));
        writer = credentials("writer"); reader = credentials("reader"); stranger = credentials("stranger");
    }
    private TestCredentials credentials(String name) throws Exception {
        KeyPair pair = generateKeyPair();
        JcaX509v3CertificateBuilder builder = certificateBuilder(new X500Name("CN=" + name), pair);
        builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(false));
        builder.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.digitalSignature));
        builder.addExtension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(new KeyPurposeId[] {KeyPurposeId.id_kp_clientAuth, KeyPurposeId.id_kp_serverAuth}));
        builder.addExtension(Extension.subjectAlternativeName, false, new GeneralNames(new GeneralName[] {
                new GeneralName(GeneralName.dNSName, "localhost"), new GeneralName(GeneralName.uniformResourceIdentifier, "spiffe://corporate.test/" + name)}));
        Path cert = directory.resolve(name + ".pem"); Path key = directory.resolve(name + "-key.pem");
        savePem(cert, builder.build(signer())); savePem(key, new PemObject("PRIVATE KEY", pair.getPrivate().getEncoded()));
        return new TestCredentials(cert, key);
    }
    private JcaX509v3CertificateBuilder certificateBuilder(X500Name name, KeyPair pair) {
        Instant now = Instant.now();
        return new JcaX509v3CertificateBuilder(issuer, new BigInteger(128, new java.security.SecureRandom()),
                Date.from(now.minusSeconds(60)), Date.from(now.plusSeconds(3600)), name, pair.getPublic());
    }
    private org.bouncycastle.operator.ContentSigner signer() throws Exception {
        return new JcaContentSignerBuilder("SHA384withECDSA").setProvider(new BouncyCastleProvider()).build(authorityKey.getPrivate());
    }
    private static KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new java.security.spec.ECGenParameterSpec("secp384r1"));
        return generator.generateKeyPair();
    }
    private void savePem(Path path, Object value) throws Exception {
        try (JcaPEMWriter writer = new JcaPEMWriter(Files.newBufferedWriter(path))) { writer.writeObject(value); }
    }
    @Override public void close() throws Exception {
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}
