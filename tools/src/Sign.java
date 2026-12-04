import com.android.apksig.ApkSigner;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.List;

/**
 * Strumento di firma usato da build.sh (riscritto il 28/11/2026).
 * Prende la chiave dal file PKCS12 e firma l'APK con gli schemi v1 e v2 (niente v3), come vuole Android 9 dell'auto.
 * Il nome «CERT» decide i file in META-INF (CERT.SF, CERT.RSA): deve restare uguale, se no l'APK non è più
 * identico a quelli pubblicati prima.
 */
public class Sign {
    private static final String SIGNER_NAME = "CERT";
    private static final int MIN_SDK = 26;

    public static void main(String[] args) throws Exception {
        if (args.length != 5) {
            System.err.println("uso: Sign <keystore.p12> <password> <alias> <in.apk> <out.apk>");
            System.exit(2);
        }
        String storePath = args[0], alias = args[2];
        char[] pass = args[1].toCharArray();
        File inApk = new File(args[3]), outApk = new File(args[4]);

        KeyStore.PrivateKeyEntry entry = readEntry(storePath, pass, alias);
        List<X509Certificate> chain = Arrays.asList((X509Certificate) entry.getCertificate());
        ApkSigner.SignerConfig signer =
                new ApkSigner.SignerConfig.Builder(SIGNER_NAME, entry.getPrivateKey(), chain).build();

        ApkSigner.Builder builder = new ApkSigner.Builder(Arrays.asList(signer));
        builder.setInputApk(inApk);
        builder.setOutputApk(outApk);
        builder.setMinSdkVersion(MIN_SDK);
        builder.setV1SigningEnabled(true);
        builder.setV2SigningEnabled(true);
        builder.setV3SigningEnabled(false);
        builder.build().sign();
        System.out.println("firmato: " + outApk.getPath());
    }

    /** Legge dal keystore la chiave privata con il suo certificato; si ferma con un messaggio chiaro se manca. */
    private static KeyStore.PrivateKeyEntry readEntry(String path, char[] pass, String alias) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream data = Files.newInputStream(Paths.get(path))) {
            store.load(data, pass);
        }
        KeyStore.Entry found = store.getEntry(alias, new KeyStore.PasswordProtection(pass));
        if (!(found instanceof KeyStore.PrivateKeyEntry)) {
            throw new IllegalStateException("nel keystore manca la chiave «" + alias + "»");
        }
        return (KeyStore.PrivateKeyEntry) found;
    }
}
