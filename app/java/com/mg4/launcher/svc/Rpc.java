package com.mg4.launcher.svc;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * Chiamate dirette ai servizi dell'auto (riscritto da capo il 16/11/2026). Ogni servizio SAIC è un binder con un nome
 * di interfaccia e un numero per ogni comando: qui si scrive la richiesta come farebbe il codice generato da AIDL
 * (nome dell'interfaccia, poi gli argomenti), si manda e si legge la risposta (prima l'eventuale errore, poi il
 * valore). Così non servono le classi SAIC.
 */
public final class Rpc {
    /** legge il valore dalla risposta */
    public interface Reader<T> {
        T read(Parcel reply);
    }

    /** scrive gli argomenti della richiesta */
    public interface Args {
        void write(Parcel request);
    }

    private Rpc() {
        // solo metodi statici
    }

    /** nessun argomento */
    public static final Args NONE = p -> { };

    /** manda il comando e restituisce il valore letto da reader (null se reader è null) */
    public static <T> T call(IBinder service, String iface, int code, Args args, Reader<T> reader) throws RemoteException {
        if (service == null) throw new RemoteException("servizio non collegato");
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(iface);
            if (args != null) args.write(in);
            service.transact(code, in, out, 0);
            out.readException();   // un errore lato servizio diventa un'eccezione qui
            return reader != null ? reader.read(out) : null;
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    /** comando senza valore di ritorno */
    public static void call(IBinder service, String iface, int code, Args args) throws RemoteException {
        call(service, iface, code, args, null);
    }

    public static int callInt(IBinder service, String iface, int code) throws RemoteException {
        Integer v = call(service, iface, code, NONE, Parcel::readInt);
        return v != null ? v : 0;
    }

    public static float callFloat(IBinder service, String iface, int code) throws RemoteException {
        Float v = call(service, iface, code, NONE, Parcel::readFloat);
        return v != null ? v : 0f;
    }

    /** i booleani AIDL viaggiano come int: diverso da 0 = vero */
    public static boolean callBool(IBinder service, String iface, int code) throws RemoteException {
        return callInt(service, iface, code) != 0;
    }

    public static String callString(IBinder service, String iface, int code) throws RemoteException {
        return call(service, iface, code, NONE, Parcel::readString);
    }

    public static IBinder callBinder(IBinder service, String iface, int code, Args args) throws RemoteException {
        return call(service, iface, code, args, Parcel::readStrongBinder);
    }

    /** oggetto restituito da AIDL: prima un int (0 = null), poi l'oggetto */
    public static <T> T readNullable(Parcel p, Reader<T> body) {
        if (p.readInt() == 0) return null;
        return body.read(p);
    }
}
