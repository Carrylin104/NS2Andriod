package org.nx2a.shell;

import android.content.Context;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.Locale;

/** The private certificate file is the only preview trust root, including in the game process. */
final class PcPairing {
    private static final int CERTIFICATE_LIMIT = 8192;

    static boolean isPreview(Context context) {
        return "org.nx2a.shell.preview".equals(context.getPackageName());
    }

    private static File certificateFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), "paired-pc.cer");
    }

    static X509Certificate read(InputStream input) throws IOException, CertificateException {
        byte[] der = RuntimeStore.read(input, CERTIFICATE_LIMIT);
        X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(der));
        if (!Arrays.equals(der, certificate.getEncoded())
                || !(certificate.getPublicKey() instanceof RSAPublicKey))
            throw new CertificateException("Expected one DER-encoded RSA certificate");
        int bits = ((RSAPublicKey) certificate.getPublicKey()).getModulus().bitLength();
        if (bits < 2048 || bits > 4096) throw new CertificateException("Unsupported RSA key size");
        return certificate;
    }

    static X509Certificate read(Context context) throws IOException, CertificateException {
        try (InputStream input = Files.newInputStream(certificateFile(context).toPath())) {
            return read(input);
        }
    }

    static String fingerprint(X509Certificate certificate) throws CertificateException {
        return RuntimeStore.hex(RuntimeStore.digest().digest(certificate.getEncoded()))
            .toUpperCase(Locale.ROOT).replaceAll("(..)(?=.)", "$1:");
    }

    static String currentFingerprint(Context context) {
        try {
            return fingerprint(read(context));
        } catch (IOException | GeneralSecurityException unavailable) {
            return "";
        }
    }

    static void pair(Context context, X509Certificate certificate) throws IOException, CertificateException {
        RuntimeStore.writeAtomically(certificateFile(context), certificate.getEncoded());
    }

    static void forget(Context context) throws IOException {
        Files.deleteIfExists(certificateFile(context).toPath());
    }

    static void publishStatus(Context context, File root) throws IOException {
        if (root == null) throw new IOException("Automatic port storage unavailable");
        // This public status is for desktop preflight only. The verifier never reads it.
        String status = currentFingerprint(context) + "\n";
        RuntimeStore.writeAtomically(new File(root, "paired-pc.txt"), status.getBytes(StandardCharsets.US_ASCII));
    }
}
