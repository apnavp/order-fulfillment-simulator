package com.css.challenge.kitchen;

import com.css.challenge.client.Action;
import com.css.challenge.client.Order;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Records the sequence of kitchen actions and echoes each one to the console. Timestamps are kept
 * strictly increasing (bumped by 1us on collision) so cause and effect never appear out of order.
 */
public class Ledger {
  private static final Logger LOGGER = LoggerFactory.getLogger(Ledger.class);

  private final List<Action> actions = new ArrayList<>();
  private long lastTimestampMicros;

  synchronized void record(
      long nowMicros, Order order, String action, StorageLocation target, String note) {
    long ts = Math.max(nowMicros, lastTimestampMicros + 1);
    lastTimestampMicros = ts;
    actions.add(new Action(Instant.EPOCH.plus(ts, ChronoUnit.MICROS), order.getId(), action, target.target()));
    LOGGER.info(
        "{} {} -> {} | {} ({}){}",
        String.format("%-7s", action),
        order.getId(),
        target.target(),
        order.getName(),
        order.getTemp(),
        note == null || note.isEmpty() ? "" : " | " + note);
  }

  public synchronized List<Action> actions() {
    return new ArrayList<>(actions);
  }
}
