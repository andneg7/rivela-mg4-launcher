import com.mg4.launcher.svc.VoceComandi;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Arrays;

/** Prova sul PC di VoceComandi: «grammatica [nomi…]», «parole», oppure «capisci» (una frase per riga da stdin). */
public class ProvaComandi {
    public static void main(String[] a) throws Exception {
        System.setOut(new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8"));
        if (a[0].equals("grammatica")) System.out.println(VoceComandi.grammatica(a.length > 1 ? Arrays.asList(a).subList(1, a.length) : null));
        else if (a[0].equals("parole")) for (String p : VoceComandi.parole()) System.out.println(p);
        else {
            BufferedReader r = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
            for (String l; (l = r.readLine()) != null; ) System.out.println(VoceComandi.capisci(l));
        }
    }
}
