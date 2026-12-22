package com.mg4.launcher.svc;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * Telefono via Bluetooth, con le funzioni standard di Android (idea presa da MG4 Dash, codice scritto qui):
 * <ul>
 * <li>rubrica e chiamate recenti: il telefono le manda all'auto (profilo PBAP) e Android le mette nei suoi archivi
 * (ContactsProvider e CallLog), da cui si leggono;</li>
 * <li>chiamata: tramite l'account vivavoce Bluetooth (HFP) di Telecom; la schermata della chiamata in corso resta
 * quella dell'auto;</li>
 * <li>sincronizzazione: si chiede al telefono collegato di rimandare rubrica e registro (metodi nascosti del profilo
 * PBAP, permessi dalla firma di sistema).</li>
 * </ul>
 * I permessi (rubrica, registro, chiamate) il launcher se li concede da solo, come per il CarService.
 */
public final class PhoneBook {
    public static final int PBAP_CLIENT = 17, HEADSET_CLIENT = 16;

    /** Una voce: nome, numero, dettaglio («Cellulare», «2 h fa»), tipo di chiamata (0 = contatto) e ora. */
    public static final class Entry {
        public final String name, number, label;
        public final int type;
        public final long date;
        public final String key;   // nome senza accenti, minuscolo: per la ricerca

        Entry(String name, String number, String label, int type, long date) {
            this.name = name;
            this.number = number;
            this.label = label;
            this.type = type;
            this.date = date;
            this.key = norm(name) + " " + number.replaceAll("[^0-9+]", "");
        }
    }

    private PhoneBook() { }

    static String norm(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    /** Si concede i permessi che servono (firma di sistema). */
    public static void ensurePermissions(Context c) {
        for (String p : new String[]{Manifest.permission.READ_CONTACTS, Manifest.permission.READ_CALL_LOG,
                Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS}) {
            if (c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) continue;
            try {
                PackageManager pm = c.getPackageManager();
                pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                        .invoke(pm, c.getPackageName(), p, android.os.Process.myUserHandle());
            } catch (Throwable e) {
                Throwable t = e.getCause() != null ? e.getCause() : e;
                Diag.put("telefono.permesso." + p.substring(p.lastIndexOf('.') + 1), "non concesso: " + t.getClass().getSimpleName());
            }
        }
    }

    /** Nome del telefono collegato in vivavoce, o null. */
    public static String connectedPhone() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) return null;
            for (BluetoothDevice d : a.getBondedDevices()) {
                try {
                    if ((Boolean) d.getClass().getMethod("isConnected").invoke(d)) return d.getName();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Chiamate recenti del telefono collegato, dalla più nuova. */
    public static List<Entry> recents(Context c, int max) {
        List<Entry> out = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE},
                null, null, CallLog.Calls.DATE + " DESC")) {
            while (q != null && q.moveToNext() && out.size() < max) {
                String number = q.getString(1);
                if (number == null || number.isEmpty()) continue;
                String name = q.getString(0);
                out.add(new Entry(name == null || name.trim().isEmpty() ? number : name, number, "", q.getInt(2), q.getLong(3)));
            }
        } catch (Exception e) {
            Diag.put("telefono.recenti", "errore: " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
        return out;
    }

    /** Rubrica del telefono collegato, per nome, senza doppioni. */
    public static List<Entry> contacts(Context c) {
        List<Entry> out = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        try (Cursor q = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.LABEL},
                null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE LOCALIZED ASC")) {
            while (q != null && q.moveToNext()) {
                String name = q.getString(0), number = q.getString(1);
                if (name == null || number == null) continue;
                if (!seen.add(name + "|" + number.replaceAll("[^0-9]", ""))) continue;
                String label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(c.getResources(), q.getInt(2), q.getString(3)).toString();
                out.add(new Entry(name, number, label, 0, 0));
            }
        } catch (Exception e) {
            Diag.put("telefono.rubrica", "errore: " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
        return out;
    }

    /** Quanti numeri ha la rubrica adesso (conteggio veloce, per capire se è cambiata), -1 se non si può leggere. */
    public static int contactCount(Context c) {
        try (Cursor q = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone._ID}, null, null, null)) {
            return q == null ? -1 : q.getCount();
        } catch (Exception e) {
            Diag.put("telefono.rubrica", "errore: " + e.getClass().getSimpleName() + " " + e.getMessage());
            return -1;
        }
    }

    /** Chiama tramite il vivavoce Bluetooth. Restituisce null se partita, altrimenti il motivo. */
    public static String call(Context c, String number) {
        String n = number == null ? "" : number.trim();
        if (n.isEmpty()) return "numero vuoto";
        try {
            TelecomManager tm = (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
            PhoneAccountHandle hfp = null;
            for (PhoneAccountHandle h : tm.getCallCapablePhoneAccounts()) {
                if (h.getComponentName().flattenToShortString().contains("HfpClientConnectionService")) { hfp = h; break; }
            }
            if (hfp == null) return "nessun telefono collegato in vivavoce";
            Bundle extras = new Bundle();
            extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, hfp);
            tm.placeCall(Uri.fromParts("tel", n, null), extras);
            Diag.put("telefono.chiamata", "partita");
            return null;
        } catch (Exception e) {
            Diag.put("telefono.chiamata", "errore: " + e.getClass().getSimpleName() + " " + e.getMessage());
            return e.getClass().getSimpleName();
        }
    }

    /** Chiede al telefono collegato di rimandare rubrica e chiamate recenti (in background, risposta nel log). */
    public static void sync(Context c) {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) return;
        boolean ok = a.getProfileProxy(c.getApplicationContext(), new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                StringBuilder log = new StringBuilder();
                for (BluetoothDevice d : proxy.getConnectedDevices()) {
                    for (String m : new String[]{"downloadPhoneBook", "downloadCallLog"}) {
                        try {
                            Object r = proxy.getClass().getMethod(m, BluetoothDevice.class).invoke(proxy, d);
                            log.append(m).append('=').append(r).append(' ');
                        } catch (Throwable e) {
                            Throwable t = e.getCause() != null ? e.getCause() : e;
                            log.append(m).append(" non disponibile (").append(t.getClass().getSimpleName()).append(") ");
                        }
                    }
                }
                Diag.put("telefono.sincronizza", log.length() == 0 ? "nessun telefono collegato (PBAP)" : log.toString());
                a.closeProfileProxy(profile, proxy);
            }

            @Override public void onServiceDisconnected(int profile) { }
        }, PBAP_CLIENT);
        if (!ok) Diag.put("telefono.sincronizza", "profilo PBAP non disponibile");
    }

    /** Telefono collegato (vivavoce o rubrica)? */
    public static boolean phoneConnected() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            return a != null && (a.getProfileConnectionState(PBAP_CLIENT) == BluetoothProfile.STATE_CONNECTED
                    || a.getProfileConnectionState(HEADSET_CLIENT) == BluetoothProfile.STATE_CONNECTED);
        } catch (Throwable e) {
            return false;
        }
    }
}
