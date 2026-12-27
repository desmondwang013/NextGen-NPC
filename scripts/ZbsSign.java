import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.HexFormat;

/** Signs a mod jar for ZombieBuddy (its ZBS signature): java ZbsSign.java <key.der> <SteamID64> <jar>.
 *  Makes the Ed25519 key if the file is not there yet. Writes <jar>.zbs and prints the public key. */
public class ZbsSign {
    public static void main(String[] a) throws Exception {
        Path keyFile = Path.of(a[0]);
        if (!Files.exists(keyFile)) {
            Files.createDirectories(keyFile.getParent());
            Files.write(keyFile, KeyPairGenerator.getInstance("Ed25519").generateKeyPair().getPrivate().getEncoded());
            System.out.println("made a new key: " + keyFile);
        }
        PrivateKey priv = KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(keyFile)));
        // The public key from the private one: sign-and-verify needs it, and it is what goes on the Steam profile.
        var edPriv = (java.security.interfaces.EdECPrivateKey) priv;
        byte[] seed = edPriv.getBytes().orElseThrow();
        // JDK has no direct "public from private" for Ed25519: derive it by the standard (RFC 8032) through a KeyPairGenerator seeded with it.
        KeyPairGenerator g = KeyPairGenerator.getInstance("Ed25519");
        g.initialize(new java.security.spec.NamedParameterSpec("Ed25519"), new SecureRandom() {
            @Override public void nextBytes(byte[] b) { System.arraycopy(seed, 0, b, 0, b.length); }
        });
        KeyPair pair = g.generateKeyPair();
        byte[] x509 = pair.getPublic().getEncoded();
        String pubHex = HexFormat.of().formatHex(x509, x509.length - 32, x509.length);
        if (a.length < 3) { System.out.println("JavaModZBS:" + pubHex); return; }
        Path jar = Path.of(a[2]);
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar)));
        byte[] message = ("ZBS:" + a[1] + ":" + sha).getBytes(StandardCharsets.UTF_8);
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(priv);
        s.update(message);
        byte[] sig = s.sign();
        Signature v = Signature.getInstance("Ed25519");
        v.initVerify(pair.getPublic());
        v.update(message);
        if (!v.verify(sig)) throw new IllegalStateException("the public key does not match the private one");
        Files.writeString(Path.of(jar + ".zbs"), "ZBS\nSteamID64:" + a[1] + "\nSignature:" + HexFormat.of().formatHex(sig) + "\n");
        System.out.println("signed " + jar.getFileName() + " sha256 " + sha);
        System.out.println("JavaModZBS:" + pubHex);
    }
}
