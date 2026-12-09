package com.rideez.app;

import android.content.ComponentName;
import android.content.Context;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick-settings tile to switch watching on/off from the notification shade. */
public class ToggleTileService extends TileService {

    public static void refresh(Context c) {
        try {
            TileService.requestListeningState(c, new ComponentName(c, ToggleTileService.class));
        } catch (Throwable ignored) {}
    }

    @Override
    public void onStartListening() {
        update();
    }

    @Override
    public void onClick() {
        boolean now = !Prefs.enabled(this);
        Prefs.setEnabled(this, now);
        Store.log("Watching " + (now ? "ON" : "OFF") + " (tile)");
        Store.emit(Store.EV_STATE, null);
        Notifier.status(this, RideWatcherService.isRunning());
        update();
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = Prefs.enabled(this);
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel(on ? "Ride Ez ON" : "Ride Ez");
        t.updateTile();
    }
}
