package com.amoah.homehq;

import com.amoah.homehq.clock.ClockRepository;
import com.amoah.homehq.clock.ClockDetailPolicy;
import com.amoah.homehq.clock.ClockStatusWorker;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class ClockRepositoryContract {
  private static final long NOW = 1767225600000L;

  public static void main(String[] args) throws Exception {
    rejectsImplausibleDate();
    warnsWhenTrustedTimeDiffersByMoreThanTwoMinutes();
    acceptsTrustedTimeWithinTwoMinutesAndDateHeaderPrecision();
    warnsWhenTrustedTimeDiffersBeyondDateHeaderPrecision();
    staysQuietWhenTrustedTimeIsUnavailable();
    identifiesTimeZoneMismatch();
    appliesClockStatusPrecedence();
    nudgesAtStartupAndAtMostOncePerMinute();
    requestsRecoveryAtTheOneMinuteBoundary();
    usesMonotonicClockForRetryLimit();
    reportsFailedRecoveryRequest();
    staysQuietButRecoversAtStartupWhileOffline();
    explainsUnavailableRecovery();
    exposesClockStatusJson();
    selectsClockDetailsFromTypedStatus();
    refreshesClockOnAnOwnedBackgroundWorker();
    shutdownSuppressesClockWorkerCallbacks();
    System.out.println("ClockRepository contract checks passed");
  }

  private static void rejectsImplausibleDate() {
    FakeClock clock = new FakeClock(0L, 0L);
    ClockRepository repository = repository(clock, ClockRepository.TrustedTime.available(0L), state(), nudger(true));

    ClockRepository.ClockStatus status = repository.refresh(true);

    assertEquals(true, status.hasWarning(), "implausible date warning");
    assertEquals("implausible_date", status.category(), "implausible date category");
  }

  private static void warnsWhenTrustedTimeDiffersByMoreThanTwoMinutes() {
    FakeClock clock = new FakeClock(NOW, 0L);
    ClockRepository repository = repository(
        clock, ClockRepository.TrustedTime.available(NOW + 180000L), state(), nudger(true));

    ClockRepository.ClockStatus status = repository.refresh(false);

    assertEquals(true, status.hasWarning(), "clock mismatch warning");
    assertEquals("clock_mismatch", status.category(), "clock mismatch category");
  }

  private static void acceptsTrustedTimeWithinTwoMinutesAndDateHeaderPrecision() {
    FakeClock clock = new FakeClock(NOW, 0L);
    ClockRepository repository = repository(
        clock, ClockRepository.TrustedTime.available(NOW + 121000L), state(), nudger(true));

    ClockRepository.ClockStatus status = repository.refresh(false);

    assertEquals(false, status.hasWarning(), "two-minute threshold warning");
    assertEquals("healthy", status.category(), "two-minute threshold category");
  }

  private static void warnsWhenTrustedTimeDiffersBeyondDateHeaderPrecision() {
    FakeClock clock = new FakeClock(NOW, 0L);
    ClockRepository repository = repository(
        clock, ClockRepository.TrustedTime.available(NOW + 121001L), state(), nudger(true));

    ClockRepository.ClockStatus status = repository.refresh(false);

    assertEquals(true, status.hasWarning(), "date header precision warning");
    assertEquals("clock_mismatch", status.category(), "date header precision category");
  }

  private static void staysQuietWhenTrustedTimeIsUnavailable() {
    FakeClock clock = new FakeClock(NOW, 0L);
    ClockRepository repository = repository(
        clock, ClockRepository.TrustedTime.unavailable("offline"), state(), nudger(true));

    ClockRepository.ClockStatus status = repository.refresh(false);

    assertEquals(false, status.hasWarning(), "offline warning");
    assertEquals("healthy", status.category(), "offline category");
    assertEquals(false, status.trustedTime().isAvailable(), "offline verification");
  }

  private static void identifiesTimeZoneMismatch() {
    FakeClock clock = new FakeClock(NOW, 0L);
    ClockRepository repository = repository(
        clock, ClockRepository.TrustedTime.available(NOW, "America/Chicago"), state(),
        nudger(true));

    ClockRepository.ClockStatus status = repository.refresh(false);

    assertEquals(true, status.hasWarning(), "timezone mismatch warning");
    assertEquals("timezone_mismatch", status.category(), "timezone mismatch category");
  }

  private static void appliesClockStatusPrecedence() {
    FakeClock clock = new FakeClock(NOW, 0L);
    FakeState device = state();
    ClockRepository repository = repository(clock,
        ClockRepository.TrustedTime.available(NOW + 180000L, "America/Chicago"),
        device, nudger(true));

    assertEquals("clock_mismatch", repository.refresh(false).category(),
        "clock mismatch takes precedence over timezone mismatch");

    clock = new FakeClock(0L, 0L);
    repository = repository(clock,
        ClockRepository.TrustedTime.available(NOW, "America/Chicago"), device, nudger(true));
    assertEquals("implausible_date", repository.refresh(false).category(),
        "implausible date takes precedence over all trusted time mismatches");
  }

  private static void nudgesAtStartupAndAtMostOncePerMinute() {
    FakeClock clock = new FakeClock(NOW, 0L);
    FakeNudger nudger = nudger(true);
    ClockRepository repository = repository(
        clock, ClockRepository.TrustedTime.available(NOW + 180000L), state(), nudger);

    repository.refresh(true);
    repository.refresh(false);
    assertEquals(1, nudger.calls, "startup and rate-limited recovery");

    clock.elapsedMillis = 60000L;
    assertEquals("requested", repository.refresh(false).recoveryReason(), "recovery after one minute");
  }

  private static void requestsRecoveryAtTheOneMinuteBoundary() {
    FakeClock clock = new FakeClock(NOW, 0L);
    FakeNudger nudger = nudger(true);
    ClockRepository repository = repository(
        clock, ClockRepository.TrustedTime.available(NOW + 180000L), state(), nudger);

    boolean startup = repository.refresh(true).hasWarning();
    assertEquals(true, startup, "one-minute boundary startup warning");
    assertEquals(1, nudger.calls, "one-minute boundary startup call count");
    clock.elapsedMillis = 60000L;
    ClockRepository.ClockStatus status = repository.refresh(false);

    assertEquals("requested", status.recoveryReason(), "one-minute recovery reason");
  }

  private static void reportsFailedRecoveryRequest() {
    FakeClock clock = new FakeClock(NOW, 0L);
    ClockRepository repository = repository(
        clock, ClockRepository.TrustedTime.available(NOW + 180000L), state(), nudger(false));

    ClockRepository.ClockStatus status = repository.refresh(true);

    assertEquals("request_failed", status.recoveryReason(), "failed recovery reason");
  }

  private static void usesMonotonicClockForRetryLimit() {
    FakeClock clock = new FakeClock(NOW, 0L);
    FakeNudger nudger = nudger(true);
    ClockRepository repository = repository(
        clock, ClockRepository.TrustedTime.available(NOW + 180000L), state(), nudger);

    repository.refresh(true);
    clock.elapsedMillis = -3600000L;
    repository.refresh(false);

    assertEquals("rate_limited", repository.refresh(false).recoveryReason(),
        "monotonic retry limit");
  }

  private static void staysQuietButRecoversAtStartupWhileOffline() {
    FakeClock clock = new FakeClock(NOW, 0L);
    FakeState offline = state();
    offline.wifiConnected = false;
    FakeNudger nudger = nudger(true);
    ClockRepository repository = new ClockRepository(
        clock, () -> ClockRepository.TrustedTime.unavailable("offline"), offline, nudger);

    ClockRepository.ClockStatus status = repository.refresh(true);

    assertEquals(false, status.hasWarning(), "startup offline warning");
    assertEquals("offline", status.recoveryReason(), "startup offline recovery");
    assertEquals("offline", status.recoveryReason(), "startup offline no request");
  }

  private static void explainsUnavailableRecovery() {
    FakeClock clock = new FakeClock(NOW, 120000L);
    FakeState noPermission = state();
    noPermission.secureSettingsGranted = false;
    ClockRepository noPermissionRepository = repository(
        clock, ClockRepository.TrustedTime.available(NOW + 180000L), noPermission, nudger(true));
    assertEquals("permission_missing", noPermissionRepository.refresh(true).recoveryReason(),
        "permission recovery reason");

    FakeState automaticTimeOff = state();
    automaticTimeOff.automaticTimeEnabled = false;
    ClockRepository automaticTimeRepository = repository(
        clock, ClockRepository.TrustedTime.available(NOW + 180000L), automaticTimeOff, nudger(true));
    assertEquals("automatic_time_disabled", automaticTimeRepository.refresh(true).recoveryReason(),
        "automatic time recovery reason");

    FakeState offline = state();
    offline.wifiConnected = false;
    ClockRepository offlineRepository = repository(
        clock, ClockRepository.TrustedTime.available(NOW + 180000L), offline, nudger(true));
    assertEquals("offline", offlineRepository.refresh(true).recoveryReason(), "offline recovery reason");
  }

  private static void exposesClockStatusJson() {
    FakeClock clock = new FakeClock(NOW, 0L);
    ClockRepository repository = repository(
        clock, ClockRepository.TrustedTime.available(NOW), state(), nudger(true));

    ClockRepository.ClockStatus status = repository.refresh(true);

    assertEquals(false, status.hasWarning(), "warning");
    assertEquals("healthy", status.category(), "category");
    assertEquals(NOW, status.lastChecked(), "last checked");
    assertEquals(true, status.automaticTimeEnabled(), "automatic time");
    assertEquals(false, status.automaticTimeZoneEnabled(), "automatic timezone");
    assertEquals(true, status.secureSettingsGranted(), "secure settings");
    assertEquals(true, status.wifiConnected(), "wifi");
    assertEquals("America/New_York", status.timeZoneId(), "timezone");
    assertEquals("requested", status.recoveryReason(), "recovery request");
  }

  private static void selectsClockDetailsFromTypedStatus() {
    FakeClock clock = new FakeClock(NOW, 0L);
    FakeState healthyState = state();
    ClockRepository.ClockStatus healthy = repository(clock,
        ClockRepository.TrustedTime.available(NOW), healthyState, nudger(true)).refresh(false);
    assertEquals("HomeHQ uses the Frameo's Android time and time zone.",
        ClockDetailPolicy.detail(healthy), "healthy detail");

    ClockRepository.ClockStatus mismatch = repository(clock,
        ClockRepository.TrustedTime.available(NOW, "Europe/Oslo"), state(), nudger(true))
        .refresh(false);
    assertEquals("The Android time zone differs from the network location time zone. Check time settings.",
        ClockDetailPolicy.detail(mismatch), "timezone detail precedence");

    FakeState noPermission = state();
    noPermission.secureSettingsGranted = false;
    ClockRepository.ClockStatus permission = repository(clock,
        ClockRepository.TrustedTime.available(NOW + 180000L), noPermission, nudger(true))
        .refresh(false);
    assertEquals("Android clock recovery needs the secure-settings permission. Check time settings.",
        ClockDetailPolicy.detail(permission), "permission detail precedence");

    FakeState noAutomaticTime = state();
    noAutomaticTime.automaticTimeEnabled = false;
    ClockRepository.ClockStatus automaticTime = repository(clock,
        ClockRepository.TrustedTime.available(NOW + 180000L), noAutomaticTime, nudger(true))
        .refresh(false);
    assertEquals("Android automatic time is off. Check time settings.",
        ClockDetailPolicy.detail(automaticTime), "automatic time detail precedence");
  }

  private static void refreshesClockOnAnOwnedBackgroundWorker() throws Exception {
    FakeClock clock = new FakeClock(NOW, 0L);
    FakeNudger nudger = nudger(true);
    ClockRepository repository = repository(clock,
        ClockRepository.TrustedTime.available(NOW + 180000L), state(), nudger);
    ClockStatusWorker worker = new ClockStatusWorker(repository, Executors.newSingleThreadExecutor());
    CountDownLatch firstCompleted = new CountDownLatch(1);
    CountDownLatch secondCompleted = new CountDownLatch(1);
    AtomicReference<Thread> firstThread = new AtomicReference<>();
    AtomicReference<Thread> secondThread = new AtomicReference<>();
    AtomicReference<String> secondRecoveryReason = new AtomicReference<>();
    Thread caller = Thread.currentThread();
    try {
      worker.refresh(true, status -> {
        firstThread.set(Thread.currentThread());
        firstCompleted.countDown();
      });
      require(firstCompleted.await(5, TimeUnit.SECONDS), "first clock refresh must finish");
      worker.refresh(true, status -> {
        secondThread.set(Thread.currentThread());
        secondRecoveryReason.set(status.recoveryReason());
        secondCompleted.countDown();
      });
      require(secondCompleted.await(5, TimeUnit.SECONDS), "second clock refresh must finish");
      require(firstThread.get() != caller, "clock check must run off the caller thread");
      require(firstThread.get() == secondThread.get(), "clock refreshes must reuse the owned worker");
      assertEquals("rate_limited", secondRecoveryReason.get(), "repository cooldown must persist");
      assertEquals(1, nudger.calls, "repository must retain its network-time cooldown");
    } finally {
      worker.close();
    }
  }

  private static void shutdownSuppressesClockWorkerCallbacks() throws Exception {
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch finished = new CountDownLatch(1);
    AtomicInteger callbacks = new AtomicInteger();
    ClockRepository repository = new ClockRepository(
        new FakeClock(NOW, 0L), () -> {
          entered.countDown();
          try {
            new CountDownLatch(1).await();
          } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
          } finally {
            finished.countDown();
          }
          return ClockRepository.TrustedTime.unavailable("offline");
        }, state(), nudger(true));
    ClockStatusWorker worker = new ClockStatusWorker(repository, Executors.newSingleThreadExecutor());
    worker.refresh(false, status -> callbacks.incrementAndGet());
    require(entered.await(5, TimeUnit.SECONDS), "clock check must start");
    worker.close();
    require(finished.await(5, TimeUnit.SECONDS), "worker shutdown must stop its active check");
    assertEquals(0, callbacks.get(), "closed worker must suppress callback publication");
  }

  private static void require(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }

  private static ClockRepository repository(
      FakeClock clock,
      ClockRepository.TrustedTime trustedTime,
      FakeState state,
      FakeNudger nudger) {
    return new ClockRepository(clock, () -> trustedTime, state, nudger);
  }

  private static FakeState state() {
    return new FakeState();
  }

  private static FakeNudger nudger(boolean result) {
    return new FakeNudger(result);
  }

  private static void assertContains(String actual, String expected, String label) {
    if (!actual.contains(expected)) {
      throw new AssertionError(label + "\nexpected: " + expected + "\nactual: " + actual);
    }
  }

  private static void assertEquals(Object expected, Object actual, String label) {
    if (!expected.equals(actual)) {
      throw new AssertionError(label + "\nexpected: " + expected + "\nactual: " + actual);
    }
  }

  private static final class FakeClock implements ClockRepository.WallClock {
    private final long currentMillis;
    private long elapsedMillis;

    private FakeClock(long currentMillis, long elapsedMillis) {
      this.currentMillis = currentMillis;
      this.elapsedMillis = elapsedMillis;
    }

    @Override
    public long currentTimeMillis() {
      return currentMillis;
    }

    @Override
    public long elapsedRealtimeMillis() {
      return elapsedMillis;
    }
  }

  private static final class FakeState implements ClockRepository.DeviceState {
    private boolean wifiConnected = true;
    private boolean automaticTimeEnabled = true;
    private boolean automaticTimeZoneEnabled = false;
    private boolean secureSettingsGranted = true;
    private String timeZoneId = "America/New_York";

    @Override
    public boolean isWifiConnected() {
      return wifiConnected;
    }

    @Override
    public boolean isAutomaticTimeEnabled() {
      return automaticTimeEnabled;
    }

    @Override
    public boolean isAutomaticTimeZoneEnabled() {
      return automaticTimeZoneEnabled;
    }

    @Override
    public boolean hasSecureSettingsPermission() {
      return secureSettingsGranted;
    }

    @Override
    public String currentTimeZoneId() {
      return timeZoneId;
    }
  }

  private static final class FakeNudger implements ClockRepository.NetworkTimeNudger {
    private final boolean result;
    private int calls;

    private FakeNudger(boolean result) {
      this.result = result;
    }

    @Override
    public boolean requestAutomaticTime() {
      calls++;
      return result;
    }
  }
}
