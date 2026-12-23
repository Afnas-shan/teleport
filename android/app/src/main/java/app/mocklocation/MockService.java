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
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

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
        for (String provider : providers) {
            Location location = new Location(provider);
            location.setLatitude(lat);
            location.setLongitude(lng);
            location.setAltitude(10.0);
            location.setAccuracy(accuracy);
            location.setSpeed(0f);
            location.setBearing(0f);
            location.setTime(System.currentTimeMillis());
            location.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
            try {
                locationManager.setTestProviderLocation(provider, location);
            } catch (SecurityException e) {
                lastError = "Mock permission lost. Select Teleport in Developer Options > Mock location app.";
            } catch (Exception ignored) {
            }
        }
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
