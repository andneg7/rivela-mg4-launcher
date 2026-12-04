package com.mg4.launcher.svc;

import android.graphics.Bitmap;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import java.util.ArrayList;
import java.util.List;

/**
 * Protocollo binder del servizio radio dell'auto (interfaccia IRadioAppService del pacchetto
 * com.saicmotor.service.radio): nomi, codici delle chiamate e lettura dei RadioBean che il servizio manda.
 * Scritto da zero per il launcher (03/12/2026): i codici e l'ordine dei campi sono quelli del servizio radio,
 * visti nel firmware e nei log dell'auto; la logica (cosa leggere, quando chiamare) resta in {@link MediaClient}.
 */
final class RadioWire {

    private RadioWire() {
        // solo metodi statici
    }

    static final String SERVICE_PKG = "com.saicmotor.service.radio";
    static final String BIND_ACTION = SERVICE_PKG + ".radioservice";
    static final String DESCRIPTOR = "com.saicmotor.sdk.radio.IRadioAppService";

    // codici da 1 a 20: gli stessi in tutte le versioni del servizio radio SWI68 analizzate
    static final int GET_FAVORITES = 7;     // elenco preferiti di una banda
    static final int TUNE_FREQUENCY = 8;    // FM/AM: banda e frequenza in kHz
    static final int TUNE_SERVICE = 9;      // DAB: indice, servizio, ensemble, servizio secondario
    static final int STEP_NEXT = 13;
    static final int STEP_PREV = 14;
    static final int SET_MUTED = 18;        // usato come pausa (false + banda), come fa la home MG
    static final int GET_CURRENT = 19;      // stazione in onda
    // comandi della sorgente (27 accende, 28 mette in pausa)
    static final int SOURCE_PLAY = 27;
    static final int SOURCE_PAUSE = 28;

    /**
     * Codici dal 21 in su: cambiano con la versione del servizio radio (-1 = non usare). In RadioService.3A111 manca
     * getLastRadioInfo e i codici successivi scalano di uno: lì il «22» delle altre versioni è orderProgram, e
     * chiamarlo salvava un promemoria DAB vuoto che faceva cadere il servizio radio a ogni avvio (0.9.1).
     * Il service following (34/39) è verificato solo sulla tabella standard.
     */
    static final class Codes {
        final String label;
        final int lastInfo, list, play, dabLogo, followSet, followGet;

        private Codes(String label, int lastInfo, int list, int play, int dabLogo, int followSet, int followGet) {
            this.label = label;
            this.lastInfo = lastInfo;
            this.list = list;
            this.play = play;
            this.dabLogo = dabLogo;
            this.followSet = followSet;
            this.followGet = followGet;
        }

        /** Tabella giusta per il nome di versione del servizio radio (senza il numero tra parentesi). */
        static Codes forVersion(String version) {
            String v = version == null ? "" : version;
            switch (v) {
                case "RadioService.3A111":
                    return new Codes("3A111 (codici da 21 spostati di uno)", -1, 21, 26, 51, -1, -1);
                case "RadioService.44231":
                case "RadioService.4C051":
                    return standard();
                default:
                    if (v.startsWith("1.0.0_EH32_SOP_")) return standard();
                    // versione mai analizzata: da 21 in su potrebbero esserci altri metodi (come in 3A111)
                    return new Codes("sconosciuta: elenco, play e logo DAB disattivati", -1, -1, -1, -1, -1, -1);
            }
        }

        private static Codes standard() {
            return new Codes("standard (verificata)", 21, 22, 27, 52, 34, 39);
        }
    }

    // ---- lettura di un RadioBean ----------------------------------------------------------------
    // Campi nell'ordine in cui il servizio li scrive (i = int, S = stringa, L = long, C = char[]):
    // enable, name, isRds, cover, frequenza, banda, stato, isCollection, sotto-nome, rssi, ensembleId, serviceId,
    // pty, secondaryServiceId, frequencyIndex, nome servizio DAB, ensemble, dlPlus, dls.
    private static final String LAYOUT = "iSiSiiiiSiiLiiiCCCC";
    private static final int AT_NAME = 1, AT_KHZ = 4, AT_BAND = 5, AT_STATE = 6, AT_SUB = 8, AT_EID = 10,
            AT_SID = 11, AT_SEC = 13, AT_INDEX = 14, AT_SERVICE = 15, AT_ENSEMBLE = 16, AT_DLS = 18;
    /** quanti campi servono: fino al nome del servizio DAB (elenchi) o fino al testo DLS (stazione in onda) */
    static final int UP_TO_SERVICE = AT_SERVICE + 1, UP_TO_TEXT = LAYOUT.length();
    // un sotto-programma DAB: due stringhe, int, long, tre int
    private static final String SUB_LAYOUT = "SSiLiii";
    /** oltre questo numero di elementi un elenco è sicuramente letto male */
    private static final int LIST_CAP = 60;

    /** I campi letti di un RadioBean; quelli non letti restano null o 0. */
    static final class Bean {
        private final Object[] f;

        private Bean(Object[] fields) {
            f = fields;
        }

        int khz() { return num(AT_KHZ); }
        int band() { return num(AT_BAND); }
        /** 1 = in onda, 2 = in pausa */
        int state() { return num(AT_STATE); }
        int ensembleId() { return num(AT_EID); }
        long serviceId() { return f[AT_SID] instanceof Long ? (Long) f[AT_SID] : 0L; }
        int secondaryId() { return num(AT_SEC); }
        int frequencyIndex() { return num(AT_INDEX); }
        /** nome RDS/stazione, mai null */
        String name() { return f[AT_NAME] == null ? "" : (String) f[AT_NAME]; }
        String subName() { return f[AT_SUB] == null ? "" : (String) f[AT_SUB]; }
        /** nome del servizio DAB senza spazi ai lati; null se il servizio non l'ha mandato */
        String service() { return chars(AT_SERVICE); }
        String ensemble() { return chars(AT_ENSEMBLE); }
        String dls() { return chars(AT_DLS); }

        private int num(int at) {
            return f.length > at && f[at] instanceof Integer ? (Integer) f[at] : 0;
        }

        private String chars(int at) {
            if (f.length <= at || f[at] == null) return null;
            return new String((char[]) f[at]).trim();
        }

        /** La stazione da comandare: banda, frequenza e identificativi DAB, con il nome da mostrare. */
        MediaClient.Station station() {
            MediaClient.Station st = new MediaClient.Station();
            st.band = band();
            st.khz = khz();
            st.sid = serviceId();
            st.eid = ensembleId();
            st.secId = secondaryId();
            st.index = frequencyIndex();
            String svc = service();
            boolean useService = st.band == MediaClient.BAND_DAB && svc != null && svc.length() > 0;
            st.name = useService ? svc : MediaClient.nz(name());
            return st;
        }
    }

    /** Legge i primi {@code count} campi di un RadioBean (il resto del parcel non si tocca). */
    static Bean readBean(Parcel p, int count) {
        Object[] out = new Object[count];
        walk(p, LAYOUT, out);
        return new Bean(out);
    }

    /** Stazione da un RadioBean letto solo fino al nome del servizio (getLastRadioInfo). */
    static MediaClient.Station readStation(Parcel p) {
        return readBean(p, UP_TO_SERVICE).station();
    }

    /**
     * Elenco di RadioBean scritto con writeTypedList: ogni elemento va letto tutto (anche immagini e sotto-programmi
     * DAB che il launcher non usa), altrimenti l'elemento dopo parte dal punto sbagliato.
     */
    static List<MediaClient.Station> readStationList(Parcel p) {
        List<MediaClient.Station> list = new ArrayList<>();
        int size = Math.min(p.readInt(), LIST_CAP);
        Object[] subFields = new Object[SUB_LAYOUT.length()];
        for (int n = 0; n < size; n++) {
            boolean present = p.readInt() != 0;
            if (!present) continue;
            MediaClient.Station st = readBean(p, UP_TO_TEXT).station();
            p.readInt();                                   // isTitle
            for (int left = p.readInt(); left > 0; left--) {   // immagini dello slideshow DAB
                if (p.readInt() != 0) Bitmap.CREATOR.createFromParcel(p);
            }
            for (int left = p.readInt(); left > 0; left--) {   // sotto-programmi DAB
                if (p.readInt() != 0) walk(p, SUB_LAYOUT, subFields);
            }
            p.readParcelable(null);                        // RadioMetadata di sistema
            list.add(st);
        }
        return list;
    }

    private static void walk(Parcel p, String layout, Object[] into) {
        for (int i = 0; i < into.length; i++) {
            char kind = layout.charAt(i);
            if (kind == 'i') into[i] = p.readInt();
            else if (kind == 'L') into[i] = p.readLong();
            else if (kind == 'S') into[i] = p.readString();
            else into[i] = p.createCharArray();
        }
    }

    // ---- comandi --------------------------------------------------------------------------------

    /** Sintonia DAB per servizio (codice 9). */
    static void tuneService(IBinder b, MediaClient.Station st) throws RemoteException {
        final int idx = st.index, eid = st.eid, sec = st.secId;
        final long sid = st.sid;
        Rpc.call(b, DESCRIPTOR, TUNE_SERVICE, p -> {
            p.writeInt(idx);
            p.writeLong(sid);
            p.writeInt(eid);
            p.writeInt(sec);
        });
    }

    /** Sintonia FM/AM per frequenza (codice 8). */
    static void tuneFrequency(IBinder b, MediaClient.Station st) throws RemoteException {
        final int band = st.band, khz = st.khz;
        Rpc.call(b, DESCRIPTOR, TUNE_FREQUENCY, p -> {
            p.writeInt(band);
            p.writeInt(khz);
        });
    }

    /** setMuted(false, banda): è la pausa usata dalla home MG. */
    static void muteOff(IBinder b, int band) throws RemoteException {
        Rpc.call(b, DESCRIPTOR, SET_MUTED, p -> {
            p.writeInt(0);
            p.writeInt(band);
        });
    }

    /** Elenco di stazioni di una banda con un codice che prende la banda come argomento (preferiti o elenco). */
    static List<MediaClient.Station> stationsOf(IBinder b, int code, int band) throws RemoteException {
        return Rpc.call(b, DESCRIPTOR, code, p -> p.writeInt(band), RadioWire::readStationList);
    }

    /** Ultima stazione ascoltata su una banda (getLastRadioInfo), o null. */
    static MediaClient.Station lastOn(IBinder b, int code, int band) throws RemoteException {
        return Rpc.call(b, DESCRIPTOR, code, p -> p.writeInt(band), p -> Rpc.readNullable(p, RadioWire::readStation));
    }

    /** True se la stazione si può sintonizzare su quella banda (DAB con servizio, FM/AM con frequenza). */
    static boolean tunable(MediaClient.Station st, int band) {
        if (st == null || st.band != band) return false;
        if (band == MediaClient.BAND_DAB) return st.sid != 0;
        return st.khz > 0;
    }
}
