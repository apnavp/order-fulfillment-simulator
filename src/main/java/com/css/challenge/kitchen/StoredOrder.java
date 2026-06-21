package com.css.challenge.kitchen;

import com.css.challenge.client.Order;

/**
 * An order sitting in storage. Freshness decays at 1x at the ideal temperature, 2x otherwise.
 * Mutated only by Kitchen under its lock, and never while inside a sorted set (the comparator
 * reads expiresAtMicros).
 */
final class StoredOrder {
  private final Order order;
  private final Temperature ideal;
  private final long seq; // comparator tie-breaker

  private StorageLocation location;
  private long freshLeftMicros; // as of lastUpdateMicros
  private long lastUpdateMicros;
  private long expiresAtMicros;

  StoredOrder(Order order, Temperature ideal, long seq, StorageLocation location, long nowMicros) {
    this.order = order;
    this.ideal = ideal;
    this.seq = seq;
    this.location = location;
    this.freshLeftMicros = order.getFreshness() * 1_000_000L;
    this.lastUpdateMicros = nowMicros;
    recomputeExpiry();
  }

  private int decayRate() {
    return location.temperature() == ideal ? 1 : 2;
  }

  // charge freshness consumed since the last update, at the current rate
  void syncFreshness(long nowMicros) {
    freshLeftMicros -= (nowMicros - lastUpdateMicros) * decayRate();
    lastUpdateMicros = nowMicros;
  }

  void relocate(StorageLocation newLocation, long nowMicros) {
    syncFreshness(nowMicros);
    location = newLocation;
    recomputeExpiry();
  }

  private void recomputeExpiry() {
    expiresAtMicros = lastUpdateMicros + Math.max(0, freshLeftMicros) / decayRate();
  }

  boolean isExpired() {
    return freshLeftMicros <= 0;
  }

  Order order() {
    return order;
  }

  Temperature ideal() {
    return ideal;
  }

  long seq() {
    return seq;
  }

  StorageLocation location() {
    return location;
  }

  long expiresAtMicros() {
    return expiresAtMicros;
  }
}
