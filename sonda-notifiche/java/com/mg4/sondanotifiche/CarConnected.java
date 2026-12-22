package com.mg4.sondanotifiche;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Il telefono si collega in Bluetooth all'auto scelta (accensione dell'auto): si mandano i numeri dopo 20 s e dopo
 * 90 s, quando il launcher è partito ed è in ascolto. Così le icone in home compaiono senza aspettare un messaggio nuovo.
 * ACTION_ACL_CONNECTED è tra i broadcast che Android consegna ancora ai ricevitori del manifest.
 */
public final class CarConnected extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        String car = c.getSharedPreferences(CarLink.PREFS, Context.MODE_PRIVATE).getString(CarLink.KEY_CAR, null);
        if (d == null || car == null || !car.equals(d.getAddress())) return;
        ObdBridge.apply(c);
        CarLink.sendLater(c, CarLink.CONNECTED_EVENT, 20_000);
        CarLink.sendLater(c, CarLink.CONNECTED_EVENT, 90_000);
    }
}
