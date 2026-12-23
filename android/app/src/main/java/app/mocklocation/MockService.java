package app.mocklocation;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationManager;
import android.location.provider.ProviderProperties;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Bundle;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class MockService extends Service {
    public static final String ACTION_START = "app.mocklocation.START";
    public static final String ACTION_STOP = "app.mocklocation.STOP";
    public static final String ACTION_UPDATE = "app.mocklocation.UPDATE";
    public static final String EXTRA_LAT = "lat";
    public static final String EXTRA_LNG = "lng";
    public static final String EXTRA_ACCURACY = "accuracy";

    public static volatile boolean running = false;
    public static volatile String lastError = null;

    private static final String CHANNEL_ID = "teleport_mock";
    private static final int NOTIFICATION_ID = 42;

    private LocationManager locationManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<String> providers = new ArrayList<>();
    private double lat = 19.0760;
    private double lng = 72.8777;
    private float accuracy = 5f;
    private boolean providersAdded = false;

    // --- Realism state (v3.1.0): smooth wander, real speed/bearing, varying
    // accuracy/altitude/satellites. This does NOT hide the mock flag;
    // Android still marks these locations as mock.
    private final Random random = new Random();
    private boolean hasCurrent = false;
    private double curLat, curLng;          // point actually being pushed (pre-jitter)
    private double prevLat, prevLng;        // previous pushed point, for speed/bearing
    private long lastPushMs = 0;
    private float currentSpeed = 0f;        // m/s, smoothed, decays when stationary
    private float currentBearing = 0f;      // degrees, last movement direction
    private double wanderX = 0, wanderY = 0; // metres, smooth random walk (<=~2.5m)
    private double altitude = 10.0;         // gentle variation around 10m
    private float accuracyFactor = 1f;      // smooth 0.7..1.3 multiplier
    private int satellites = 11;            // GPS extras, walks 8..14

    private final Runnable pushRunnable = new Runnable() {
        @Override
        public void run() {
            pushLocation();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String action = intent.getAction();
            if (ACTION_STOP.equals(action)) {
                stopMocking();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                return START_NOT_STICKY;
            }
            if (intent.hasExtra(EXTRA_LAT)) lat = intent.getDoubleExtra(EXTRA_LAT, lat);
            if (intent.hasExtra(EXTRA_LNG)) lng = intent.getDoubleExtra(EXTRA_LNG, lng);
            if (intent.hasExtra(EXTRA_ACCURACY)) accuracy = intent.getFloatExtra(EXTRA_ACCURACY, accuracy);
            if (ACTION_UPDATE.equals(action)) {
                if (running) {
                    pushLocation();
                    updateNotification();
                }
                return START_STICKY;
            }
        }
        startForegroundWithNotification();
        if (!providersAdded) {
            try {
                addProviders();
                providersAdded = true;
                lastError = null;
            } catch (SecurityException e) {
                lastError = "Not allowed yet. Go to Settings > Developer Options > "
                        + "Mock location app and select Teleport, then tap Start again.";
                running = false;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                return START_NOT_STICKY;
            } catch (Exception e) {
                lastError = "Could not start mock location: " + e.getMessage();
                running = false;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                return START_NOT_STICKY;
            }
        }
        running = true;
        handler.removeCallbacks(pushRunnable);
        handler.post(pushRunnable);
        return START_STICKY;
    }

    private void addProviders() {
        providers.clear();
        providers.add(LocationManager.GPS_PROVIDER);
        providers.add(LocationManager.NETWORK_PROVIDER);
        if (Build.VERSION.SDK_INT >= 31) {
            providers.add(LocationManager.FUSED_PROVIDER);
        }
        for (String provider : providers) {
            try {
                locationManager.removeTestProvider(provider);
            } catch (Exception ignored) {
            }
            if (Build.VERSION.SDK_INT >= 31) {
                ProviderProperties properties = new ProviderProperties.Builder()
                        .setHasAltitudeSupport(true)
                        .setHasSpeedSupport(true)
                        .setHasBearingSupport(true)
                        .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                        .setAccuracy(ProviderProperties.ACCURACY_FINE)
                        .build();
                locationManager.addTestProvider(provider, properties);
            } else {
                locationManager.addTestProvider(provider,
                        false, false, false, false, true, true, true,
                        0, 5);
            }
            locationManager.setTestProviderEnabled(provider, true);
        }
    }

    private void pushLocation() {
        if (!providersAdded) return;
        long nowMs = SystemClock.elapsedRealtime();
        double dt = lastPushMs == 0 ? 1.0
                : Math.max(0.05, Math.min(2.0, (nowMs - lastPushMs) / 1000.0));
        lastPushMs = nowMs;

        // --- Move current point toward target ---
        if (!hasCurrent) {
            curLat = lat; curLng = lng; hasCurrent = true;
            prevLat = curLat; prevLng = curLng;
        } else {
            double distToTarget = distanceMetres(curLat, curLng, lat, lng);
            if (distToTarget > 500) {
                // Far jump: instant teleport, as users expect for testing.
                curLat = lat; curLng = lng;
                prevLat = curLat; prevLng = curLng;
                currentSpeed = 0f;
            } else if (distToTarget > 3) {
                // Small move: glide at a realistic pace (walk..slow drive).
                double glideSpeed = Math.max(1.4, Math.min(12.0, distToTarget / 2.5));
                double step = Math.min(distToTarget, glideSpeed * dt);
                double frac = step / distToTarget;
                curLat += (lat - curLat) * frac;
                curLng += (lng - curLng) * frac;
            } else {
                // Joystick / tiny move: follow directly.
                curLat = lat; curLng = lng;
            }
        }

        // --- Real speed + bearing from actual movement ---
        double moved = distanceMetres(prevLat, prevLng, curLat, curLng);
        double instantSpeed = moved / dt;
        if (moved > 0.15) {
            currentBearing = (float) bearingDegrees(prevLat, prevLng, curLat, curLng);
            currentSpeed = (float) (currentSpeed * 0.4 + instantSpeed * 0.6);
        } else {
            currentSpeed *= 0.5f; // decay to 0 when stationary
            if (currentSpeed < 0.05f) currentSpeed = 0f;
        }
        prevLat = curLat; prevLng = curLng;
        boolean moving = currentSpeed > 0.3f;

        // --- Natural wander: smooth random walk within ~2.5m ---
        double jitterScale = moving ? 0.35 : 1.0;
        wanderX = clamp(wanderX * 0.97 + (random.nextDouble() - 0.5) * 0.7 * jitterScale, -2.5, 2.5);
        wanderY = clamp(wanderY * 0.97 + (random.nextDouble() - 0.5) * 0.7 * jitterScale, -2.5, 2.5);

        // --- Gentle altitude / accuracy / satellite variation ---
        altitude = clamp(altitude + (random.nextDouble() - 0.5) * 0.12, 8.0, 12.0);
        accuracyFactor = (float) clamp(
                accuracyFactor + (random.nextDouble() - 0.5) * 0.08, 0.7, 1.3);
        if (random.nextInt(6) == 0) {
            satellites = Math.max(8, Math.min(14,
                    satellites + (random.nextBoolean() ? 1 : -1)));
        }

        long wallTime = System.currentTimeMillis();
        long elapsedNanos = SystemClock.elapsedRealtimeNanos();
        for (String provider : providers) {
            // Per-provider consistent offsets: GPS truest, network coarsest.
            double offX = wanderX, offY = wanderY;
            float providerAccuracy;
            if (LocationManager.NETWORK_PROVIDER.equals(provider)) {
                offX += 6.0; offY -= 4.0;
                providerAccuracy = Math.max(accuracy * 4f, 25f) * accuracyFactor;
            } else if (LocationManager.FUSED_PROVIDER.equals(provider)) {
                offX += 0.8; offY -= 0.6;
                providerAccuracy = Math.max(accuracy * 1.3f, 3f) * accuracyFactor;
            } else { // GPS
                providerAccuracy = Math.max(accuracy, 2f) * accuracyFactor;
            }
            double[] shifted = shiftMetres(curLat, curLng, offX, offY);

            Location location = new Location(provider);
            location.setLatitude(shifted[0]);
            location.setLongitude(shifted[1]);
            location.setAltitude(altitude);
            location.setAccuracy(providerAccuracy);
            location.setSpeed(currentSpeed);
            location.setBearing(currentBearing);
            if (Build.VERSION.SDK_INT >= 26) {
                location.setVerticalAccuracyMeters(3f + accuracyFactor * 2f);
                location.setSpeedAccuracyMetersPerSecond(moving ? 0.3f : 0.1f);
                location.setBearingAccuracyDegrees(moving ? 8f : 25f);
            }
            if (LocationManager.GPS_PROVIDER.equals(provider)) {
                Bundle extras = new Bundle();
                extras.putInt("satellites", satellites);
                location.setExtras(extras);
            }
            location.setTime(wallTime);
            location.setElapsedRealtimeNanos(elapsedNanos);
            try {
                locationManager.setTestProviderLocation(provider, location);
            } catch (SecurityException e) {
                lastError = "Mock permission lost. Select Teleport in Developer Options > Mock location app.";
            } catch (Exception ignored) {
            }
        }
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double distanceMetres(double lat1, double lng1,
                                         double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 6371000.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private static double bearingDegrees(double lat1, double lng1,
                                         double lat2, double lng2) {
        double dLng = Math.toRadians(lng2 - lng1);
        double y = Math.sin(dLng) * Math.cos(Math.toRadians(lat2));
        double x = Math.cos(Math.toRadians(lat1)) * Math.sin(Math.toRadians(lat2))
                - Math.sin(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.cos(dLng);
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
    }

    /** Shift a point by east/north metres; returns {lat, lng}. */
    private static double[] shiftMetres(double lat, double lng,
                                        double eastM, double northM) {
        double newLat = lat + northM / 111320.0;
        double newLng = lng + eastM
                / (111320.0 * Math.max(0.01, Math.cos(Math.toRadians(lat))));
        return new double[]{newLat, newLng};
    }

    private void stopMocking() {
        handler.removeCallbacks(pushRunnable);
        running = false;
        if (providersAdded && locationManager != null) {
            for (String provider : providers) {
                try {
                    locationManager.setTestProviderEnabled(provider, false);
                } catch (Exception ignored) {
                }
                try {
                    locationManager.removeTestProvider(provider);
                } catch (Exception ignored) {
                }
            }
        }
        providersAdded = false;
        hasCurrent = false;
        lastPushMs = 0;
        currentSpeed = 0f;
    }

    @Override
    public void onDestroy() {
        stopMocking();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Teleport mock location", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Shows while Teleport is mocking your location");
            manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Teleport is mocking location")
                .setContentText(String.format(java.util.Locale.US, "%.6f, %.6f", lat, lng))
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build();
    }

    private void startForegroundWithNotification() {
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
    }
}
