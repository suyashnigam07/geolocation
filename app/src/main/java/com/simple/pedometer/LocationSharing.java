package com.simple.pedometer;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.os.Build;

import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shares your live location with the friends you added (the readers of your
 * Firestore user document). Updates come from Google's fused location
 * provider through a PendingIntent, so they keep arriving when the app is
 * closed (with "Allow all the time" location permission). Android limits
 * background updates to a few per hour; while the app is open they are faster.
 */
final class LocationSharing {

    private static final String PREFS = "location_sharing";
    private static final String KEY_ENABLED = "enabled";
    /** Ask for an update about this often, and only when moved this far. */
    private static final long INTERVAL_MILLIS = 5 * 60_000;
    private static final float MIN_DISTANCE_METERS = 30;

    private LocationSharing() {
    }

    static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false);
    }

    static boolean hasForegroundPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    static boolean hasBackgroundPermission(Context context) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                || context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        == PackageManager.PERMISSION_GRANTED;
    }

    /** Turns sharing on: sends the current location now and keeps sending updates. */
    static Task<Void> enable(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, true).apply();
        startUpdates(context);
        return sendCurrentLocation(context);
    }

    /** Turns sharing off and deletes your location from the server. */
    static Task<Void> disable(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply();
        LocationServices.getFusedLocationProviderClient(context).removeLocationUpdates(pendingIntent(context));
        if (!Friends.isSignedIn()) return Tasks.forResult(null);
        return FirebaseFirestore.getInstance().collection("locations")
                .document(Friends.user().getUid()).delete();
    }

    /** (Re)starts background updates if sharing is on, e.g. after a restart. */
    @SuppressLint("MissingPermission")
    static void startUpdates(Context context) {
        if (!isEnabled(context) || !hasForegroundPermission(context)) return;
        LocationRequest request = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, INTERVAL_MILLIS)
                .setMinUpdateIntervalMillis(INTERVAL_MILLIS / 2)
                .setMinUpdateDistanceMeters(MIN_DISTANCE_METERS)
                .build();
        try {
            LocationServices.getFusedLocationProviderClient(context)
                    .requestLocationUpdates(request, pendingIntent(context));
        } catch (SecurityException e) {
            // Permission was taken away; sharing resumes once it is given again.
        }
    }

    @SuppressLint("MissingPermission")
    static Task<Void> sendCurrentLocation(Context context) {
        if (!hasForegroundPermission(context)) return Tasks.forResult(null);
        try {
            return LocationServices.getFusedLocationProviderClient(context)
                    .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                    .continueWithTask(t -> t.isSuccessful() && t.getResult() != null
                            ? publish(context, t.getResult()) : Tasks.forResult(null));
        } catch (SecurityException e) {
            return Tasks.forResult(null);
        }
    }

    /** Writes a location for your friends, if sharing is on and you're signed in. */
    static Task<Void> publish(Context context, Location location) {
        if (!isEnabled(context) || !Friends.isSetUp(context)) return Tasks.forResult(null);
        String uid = Friends.user().getUid();
        FirebaseFirestore db = FirebaseFirestore.getInstance();
        // The rules require the readers to match your user document exactly.
        return db.collection("users").document(uid).get().continueWithTask(t -> {
            DocumentSnapshot me = t.getResult();
            Object readers = me.exists() ? me.get("readers") : null;
            Map<String, Object> data = new HashMap<>();
            data.put("name", Friends.myName(context));
            data.put("lat", location.getLatitude());
            data.put("lng", location.getLongitude());
            data.put("accuracy", (double) location.getAccuracy());
            data.put("readers", readers instanceof List ? readers : new java.util.ArrayList<String>());
            data.put("updated", FieldValue.serverTimestamp());
            return db.collection("locations").document(uid).set(data);
        });
    }

    private static PendingIntent pendingIntent(Context context) {
        // Mutable: Google Play services adds the location to it.
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0);
        return PendingIntent.getBroadcast(context, 2,
                new Intent(context, LocationUpdateReceiver.class), flags);
    }
}
