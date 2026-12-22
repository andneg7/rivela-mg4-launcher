package com.mg4.sondanotifiche;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Environment;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * v11 (l'utente 22/12: «posso ascoltare i vocali via whatsapp?» · «proviamo»): trova sul telefono il file del vocale di
 * cui parla una notifica di WhatsApp. La notifica dice solo «🎤 Messaggio vocale (0:12)»: il file si riconosce dalla
 * durata e dall'ora in cui è stato scaricato. Se resta un dubbio non si manda niente: meglio nessun audio che quello di
 * un'altra persona. Solo lettura: nessun file viene copiato, cambiato o cancellato.
 */
final class VoiceNotes {
    /** ~10 minuti di vocale; deve restare uguale a MsgProbe.MAX_VOICE nel launcher */
    static final int MAX_BYTES = 1_500_000;
    /** il file arriva di solito pochi secondi dopo il messaggio: entro questo tempo basta il più vicino */
    private static final long NEAR_MS = 3 * 60_000;
    /** due file della stessa durata: si sceglie il più vicino solo se l'altro è più lontano di così */
    private static final long CLEAR_MS = 20_000;
    /** orologio del telefono e ora del messaggio (server) possono differire di poco */
    private static final long SKEW_MS = 60_000;
    /** cartelle settimanali più recenti da guardare (nomi tipo 202651) */
    private static final int WEEKS = 3;
    private static final String[] ROOTS = {
            "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes",
            "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Voice Notes",
            "WhatsApp/Media/WhatsApp Voice Notes"};
    private static final String MIC = "\uD83C\uDFA4";   // 🎤
    private static final Pattern DURATION = Pattern.compile("\\((?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})\\)");

    /** un vocale annunciato all'auto */
    static final class Note {
        final String id;
        final long time;
        /** durata scritta nella notifica, in secondi; -1 se non c'è */
        final int seconds;

        Note(String id, long time, int seconds) {
            this.id = id;
            this.time = time;
            this.seconds = seconds;
        }
    }

    private VoiceNotes() { }

    static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    /** il testo della notifica è quello di un vocale? */
    static boolean isVoice(String body) {
        String s = body.trim().toLowerCase(java.util.Locale.ROOT);
        boolean named = s.contains("messaggio vocale") || s.contains("voice message");
        return s.startsWith(MIC) ? named || seconds(s) >= 0 : named && seconds(s) >= 0;
    }

    static int seconds(String body) {
        Matcher m = DURATION.matcher(body);
        if (!m.find()) return -1;
        int h = m.group(1) == null ? 0 : Integer.parseInt(m.group(1));
        return h * 3600 + Integer.parseInt(m.group(2)) * 60 + Integer.parseInt(m.group(3));
    }

    /**
     * File dei vocali annunciati; chi manca nella mappa non è ancora scaricato o non è sicuro. Si guardano tutti insieme,
     * dal più vecchio, perché un file già dato a un messaggio non vada anche a un altro.
     */
    static Map<String, File> find(List<Note> notes) {
        return match(notes, recentFiles(roots()));
    }

    static Map<String, File> match(List<Note> notes, List<File> files) {
        List<Note> order = new ArrayList<>(notes);
        Collections.sort(order, (a, b) -> Long.compare(a.time, b.time));
        Map<String, File> out = new java.util.HashMap<>();
        Set<File> used = new HashSet<>();
        for (int i = 0; i < order.size(); i++) {
            Note n = order.get(i);
            File best = null;
            long bestGap = Long.MAX_VALUE, nextGap = Long.MAX_VALUE;
            int fits = 0;
            for (File f : files) {
                long at = f.lastModified();
                if (used.contains(f) || at < n.time - SKEW_MS) continue;
                // senza durata nella notifica valgono solo i file arrivati subito dopo il messaggio
                if (n.seconds < 0 && at > n.time + NEAR_MS) continue;
                if (n.seconds >= 0 && !sameLength(f, n.seconds)) continue;
                fits++;
                long gap = Math.abs(at - n.time);
                if (gap < bestGap) {
                    nextGap = bestGap;
                    bestGap = gap;
                    best = f;
                } else {
                    nextGap = Math.min(nextGap, gap);
                }
            }
            if (best == null) continue;
            if (fits > 1) {
                // più file possibili (può esserci anche un vocale mandato da te): va bene se il più vicino è netto, o se
                // ci sono altrettanti messaggi uguali vicini (più vocali di fila), presi in ordine
                int alike = 0;
                for (int k = i; k < order.size(); k++) {
                    Note o = order.get(k);
                    if (Math.abs(o.seconds - n.seconds) <= 3 && o.time - n.time <= NEAR_MS) alike++;
                }
                boolean clear = nextGap - bestGap >= CLEAR_MS;
                if (bestGap > NEAR_MS || (!clear && fits > alike)) continue;   // dubbio: non si manda
            }
            used.add(best);
            out.put(n.id, best);
        }
        return out;
    }

    private static boolean sameLength(File f, int seconds) {
        double d = oggSeconds(f);
        return d >= 0 && Math.abs(d - seconds) <= 1.5;   // WhatsApp arrotonda ai secondi
    }

    /** per la schermata: quanti vocali si vedono e la data dell'ultimo */
    static String summary() {
        int count = 0;
        long last = 0;
        for (File root : roots()) {
            for (File dir : dirs(root, Integer.MAX_VALUE)) {
                for (File f : voices(dir)) {
                    count++;
                    last = Math.max(last, f.lastModified());
                }
            }
        }
        if (count == 0) return "Nessun vocale visibile nella cartella di WhatsApp";
        return "✓ Attivo · " + count + " vocali visibili, ultimo "
                + new java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.ITALY).format(new java.util.Date(last));
    }

    private static List<File> roots() {
        List<File> out = new ArrayList<>();
        for (String r : ROOTS) out.add(new File(Environment.getExternalStorageDirectory(), r));
        return out;
    }

    static List<File> recentFiles(List<File> roots) {
        List<File> out = new ArrayList<>();
        for (File root : roots) for (File dir : dirs(root, WEEKS)) out.addAll(voices(dir));
        return out;
    }

    /** la cartella stessa e le sue settimane più recenti */
    private static List<File> dirs(File root, int weeks) {
        List<File> out = new ArrayList<>();
        File[] subs = root.listFiles(File::isDirectory);
        if (subs == null) return out;   // cartella assente o non leggibile
        out.add(root);
        Arrays.sort(subs, (a, b) -> b.getName().compareTo(a.getName()));
        for (int i = 0; i < subs.length && i < weeks; i++) out.add(subs[i]);
        return out;
    }

    private static List<File> voices(File dir) {
        File[] f = dir.listFiles((d, name) -> name.toLowerCase(java.util.Locale.ROOT).endsWith(".opus"));
        return f == null ? Collections.<File>emptyList() : Arrays.asList(f);
    }

    /**
     * Durata di un file Ogg/Opus: l'ultima pagina «OggS» porta la posizione finale in campioni a 48 kHz (8 byte dopo i
     * primi 6). -1 se non si legge.
     */
    static double oggSeconds(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            int n = (int) Math.min(65_536 + 27, r.length());
            byte[] b = new byte[n];
            r.seek(r.length() - n);
            r.readFully(b);
            for (int i = n - 27; i >= 0; i--) {
                if (b[i] != 'O' || b[i + 1] != 'g' || b[i + 2] != 'g' || b[i + 3] != 'S' || b[i + 4] != 0) continue;
                long samples = 0;
                for (int k = 7; k >= 0; k--) samples = samples << 8 | (b[i + 6 + k] & 0xFF);
                return samples < 0 ? -1 : samples / 48_000.0;
            }
            return -1;
        } catch (IOException e) {
            return -1;   // tolto o non leggibile: per la ricerca non esiste
        }
    }
}
