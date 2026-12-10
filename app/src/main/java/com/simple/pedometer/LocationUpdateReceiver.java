package com.simple.pedometer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.os.Handler;
import android.os.Looper;

import com.google.android.gms.location.LocationResult;

/** Receives location updates (also when the app is closed) and shares them with friends. */
public class LocationUpdateReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!LocationResult.hasResult(intent)) return;
        LocationResult result = LocationResult.extractResult(intent);
        Location location = result == null ? null : result.getLastLocation();
        if (location == null) return;

        PendingResult pending = goAsync();
        boolean[] finished = {false};
        Runnable finish = () -> {
            if (!finished[0]) {
                finished[0] = true;
                pending.finish();
            }
        };
        LocationSharing.publish(context, location).addOnCompleteListener(t -> finish.run());
        // Give up after a few seconds without internet; the next update tries again.
        new Handler(Looper.getMainLooper()).postDelayed(finish, 8000);
    }
}
