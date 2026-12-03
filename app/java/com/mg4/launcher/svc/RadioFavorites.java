package com.mg4.launcher.svc;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * Chat D: salvare e togliere i preferiti della radio FM/DAB di serie (scritto da zero il 17/11/2026).
 *
 * Come funzionano i comandi lo dice il file dell'APK del servizio radio, letto nel log dell'utente (radio.preferiti.dex):
 * <ul>
 *   <li>3 addCollection(RadioBean): la radio guarda solo il tipo (banda), la frequenza (FM) e servizio + ensemble (DAB)
 *       del RadioBean; poi segna come preferita anche la stazione in ascolto.</li>
 *   <li>4 cancelCollection(banda, frequenza in kHz) per FM/AM.</li>
 *   <li>5 cancelDabCollection(servizio, ensemble) per il DAB.</li>
 *   <li>7 getCollectionList(banda): la lista, di cui qui basta il numero di elementi per controllare l'esito.</li>
 *   <li>19 getCurrentRadioInfo(): il RadioBean della stazione in ascolto.</li>
 * </ul>
 * Questi codici sono sotto il 21, quindi uguali su tutte le versioni di firmware note (i codici da 21 in su cambiano).
 * Il comando «svuota tutti» (6) NON è usato: va messo solo se l'utente lo chiede.
 * Log: {@code radio.preferiti.comando} con comando, argomenti e numero di preferiti prima e dopo.
 */
final class RadioFavorites {
    static final int ADD = 3, CANCEL = 4, CANCEL_DAB = 5, LIST = 7, CURRENT = 19;
    static final int BAND_FM = 2, BAND_DAB = 4;

    private RadioFavorites() { }

    /** I campi di RadioBean, nell'ordine in cui il servizio li scrive nel Parcel. */
    private static final class Bean {
        int enable, isRds, khz, type, state, isCollection, rssi, eid, pty, secId, index, isTitle;
        long sid;
        String name, cover, sub;
        char[] service, ensemble, dlPlus, dls;
    }

    private static Bean read(Parcel q) {
        Bean b = new Bean();
        b.enable = q.readInt();
        b.name = q.readString();
        b.isRds = q.readInt();
        b.cover = q.readString();
        b.khz = q.readInt();
        b.type = q.readInt();
        b.state = q.readInt();
        b.isCollection = q.readInt();
        b.sub = q.readString();
        b.rssi = q.readInt();
        b.eid = q.readInt();
        b.sid = q.readLong();
        b.pty = q.readInt();
        b.secId = q.readInt();
        b.index = q.readInt();
        b.service = q.createCharArray();
        b.ensemble = q.createCharArray();
        b.dlPlus = q.createCharArray();
        b.dls = q.createCharArray();
        b.isTitle = q.readInt();
        return b;   // il resto (slideshow, sotto-programmi, metadati) non serve
    }

    /** Scrive il RadioBean con lo stesso ordine; slideshow e sotto-programmi vuoti, metadati nulli. */
    private static void write(Parcel p, Bean b, boolean collection) {
        p.writeInt(1);                 // oggetto presente (AIDL)
        p.writeInt(b.enable);
        p.writeString(b.name);
        p.writeInt(b.isRds);
        p.writeString(b.cover);
        p.writeInt(b.khz);
        p.writeInt(b.type);
        p.writeInt(b.state);
        p.writeInt(collection ? 1 : 0);
        p.writeString(b.sub);
        p.writeInt(b.rssi);
        p.writeInt(b.eid);
        p.writeLong(b.sid);
        p.writeInt(b.pty);
        p.writeInt(b.secId);
        p.writeInt(b.index);
        p.writeCharArray(b.service);
        p.writeCharArray(b.ensemble);
        p.writeCharArray(b.dlPlus);
        p.writeCharArray(b.dls);
        p.writeInt(b.isTitle);
        p.writeInt(0);                 // slideshow DAB: nessuna immagine
        p.writeInt(0);                 // sotto-programmi DAB: nessuno
        p.writeParcelable(null, 0);    // metadati: nessuno
    }

    /** Numero di preferiti della banda (il primo numero della lista è la sua lunghezza). */
    private static int count(IBinder svc, String iface, int band) throws RemoteException {
        Integer n = Rpc.call(svc, iface, LIST, p -> p.writeInt(band), Parcel::readInt);
        return n == null ? -1 : n;
    }

    /**
     * Salva (add) o toglie la stazione in ascolto dai preferiti. Restituisce true se il numero dei preferiti è
     * cambiato come previsto (+1 / -1; per «salva» va bene anche invariato se c'era già).
     */
    static boolean set(IBinder svc, String iface, boolean add) throws RemoteException {
        Bean cur = Rpc.call(svc, iface, CURRENT, Rpc.NONE, p -> Rpc.readNullable(p, RadioFavorites::read));
        if (cur == null) {
            Diag.put("radio.preferiti.comando", (add ? "salva" : "togli") + ": nessuna stazione in ascolto");
            return false;
        }
        boolean dab = cur.type == BAND_DAB;
        if (!dab && cur.type != BAND_FM) {
            Diag.put("radio.preferiti.comando", (add ? "salva" : "togli") + ": banda " + cur.type + " non gestita");
            return false;
        }
        String what = (dab ? "DAB servizio " + cur.sid + " ensemble " + cur.eid : "FM " + cur.khz + " kHz")
                + " «" + (cur.name == null ? "" : cur.name) + "»";
        int before = count(svc, iface, cur.type);
        String cmd;
        if (add) {
            cmd = "addCollection(3) RadioBean banda " + cur.type;
            Rpc.call(svc, iface, ADD, p -> write(p, cur, true));
        } else if (dab) {
            cmd = "cancelDabCollection(5) (" + (int) cur.sid + ", " + cur.eid + ")" + (cur.sid > Integer.MAX_VALUE ? " ATTENZIONE: servizio oltre 31 bit" : "");
            Rpc.call(svc, iface, CANCEL_DAB, p -> {
                p.writeInt((int) cur.sid);
                p.writeInt(cur.eid);
            });
        } else {
            cmd = "cancelCollection(4) (" + cur.type + ", " + cur.khz + ")";
            Rpc.call(svc, iface, CANCEL, p -> {
                p.writeInt(cur.type);
                p.writeInt(cur.khz);
            });
        }
        int after = before;
        // il servizio aggiorna l'elenco di preferiti in modo asincrono: qualche tentativo breve
        for (int i = 0; i < 6; i++) {
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                break;
            }
            after = count(svc, iface, cur.type);
            if (after != before) break;
        }
        boolean ok = add ? after >= before && (after > before || cur.isCollection != 0) : after < before;
        Diag.put("radio.preferiti.comando", cmd + " · " + what + " · preferiti " + before + " → " + after + (ok ? " · riuscito" : " · NON cambiato"));
        return ok;
    }
}
