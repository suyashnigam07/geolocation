package com.simple.pedometer;

import android.app.Activity;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.firebase.Timestamp;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.CopyrightOverlay;
import org.osmdroid.views.overlay.Marker;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** OpenStreetMap with the live location of you and the friends who share theirs. */
public class FriendsMapActivity extends Activity {

    /** One person on the map. */
    private static final class Person {
        String name;
        GeoPoint point;
        long updatedMillis;
        double accuracy;
        boolean sharing;
        Marker marker;
    }

    private MapView map;
    private LinearLayout list;
    private final Map<String, Person> people = new LinkedHashMap<>();
    private boolean zoomedToFit;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // OpenStreetMap asks apps to identify themselves; keep the tile cache in app storage.
        IConfigurationProvider config = Configuration.getInstance();
        config.setUserAgentValue(getPackageName());
        config.setOsmdroidBasePath(new File(getCacheDir(), "osmdroid"));
        config.setOsmdroidTileCache(new File(getCacheDir(), "osmdroid/tiles"));

        setContentView(R.layout.activity_friends_map);
        list = findViewById(R.id.map_list);
        map = findViewById(R.id.map);
        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setMultiTouchControls(true);
        map.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        map.getOverlays().add(new CopyrightOverlay(this));
        map.getController().setZoom(4.0);

        if (!Friends.isSetUp(this)) {
            finish();
            return;
        }
        FirebaseFirestore db = FirebaseFirestore.getInstance();
        listen(db, Friends.user().getUid(), "You");
        for (Friends.Friend friend : Friends.friends(this)) {
            listen(db, friend.uid, friend.code.isEmpty() ? "Friend" : friend.code);
        }
    }

    /** Follows one person's shared location while the map is open. */
    private void listen(FirebaseFirestore db, String uid, String fallbackName) {
        Person person = new Person();
        person.name = fallbackName;
        people.put(uid, person);
        db.collection("locations").document(uid).addSnapshotListener(this, (doc, e) -> {
            // A friend who isn't sharing (or hasn't added you back) can't be read.
            person.sharing = e == null && doc != null && doc.exists() && doc.getDouble("lat") != null;
            if (person.sharing) update(person, doc, "You".equals(fallbackName));
            render();
        });
    }

    private void update(Person person, DocumentSnapshot doc, boolean isMe) {
        if (!isMe && doc.getString("name") != null) person.name = doc.getString("name");
        person.point = new GeoPoint(doc.getDouble("lat"), doc.getDouble("lng"));
        Double accuracy = doc.getDouble("accuracy");
        person.accuracy = accuracy == null ? 0 : accuracy;
        Timestamp updated = doc.getTimestamp("updated");
        person.updatedMillis = updated == null ? System.currentTimeMillis() : updated.toDate().getTime();
        if (person.marker == null) {
            person.marker = new Marker(map);
            person.marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            map.getOverlays().add(person.marker);
        }
        person.marker.setPosition(person.point);
        person.marker.setTitle(person.name);
        person.marker.setSnippet(ago(person.updatedMillis));
    }

    private void render() {
        List<GeoPoint> points = new ArrayList<>();
        list.removeAllViews();
        for (Person p : people.values()) {
            String detail = p.sharing
                    ? "Updated " + ago(p.updatedMillis)
                            + String.format(Locale.getDefault(), " · within %d m", Math.round(p.accuracy))
                    : "Not sharing their location";
            list.addView(row(p.name, detail, p.sharing ? v -> {
                map.getController().animateTo(p.point, 16.0, 600L);
                p.marker.showInfoWindow();
            } : null));
            if (p.sharing) points.add(p.point);
        }
        map.invalidate();
        if (!zoomedToFit && !points.isEmpty()) {
            zoomedToFit = true;
            map.post(() -> {
                if (points.size() == 1) {
                    map.getController().setZoom(16.0);
                    map.getController().setCenter(points.get(0));
                } else {
                    map.zoomToBoundingBox(BoundingBox.fromGeoPoints(points).increaseByScale(1.3f), false);
                }
            });
        }
    }

    private static String ago(long millis) {
        return DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS).toString();
    }

    private View row(String title, String detail, View.OnClickListener onClick) {
        float density = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, (int) (10 * density), 0, (int) (4 * density));
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTextColor(getColor(R.color.text_primary));
        TextView d = new TextView(this);
        d.setText(detail);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        d.setTextColor(getColor(R.color.text_secondary));
        row.addView(t);
        row.addView(d);
        if (onClick != null) {
            TypedValue ripple = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
            row.setBackgroundResource(ripple.resourceId);
            row.setOnClickListener(onClick);
        }
        return row;
    }

    @Override
    protected void onResume() {
        super.onResume();
        map.onResume();
        // Keep your own dot fresh while looking at the map.
        LocationSharing.sendCurrentLocation(this);
    }

    @Override
    protected void onPause() {
        map.onPause();
        super.onPause();
    }
}
