package com.css.challenge;

import com.css.challenge.client.Action;
import com.css.challenge.client.Client;
import com.css.challenge.client.Order;
import com.css.challenge.client.Problem;
import com.css.challenge.kitchen.Kitchen;
import com.css.challenge.kitchen.Ledger;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

@Command(name = "challenge", showDefaultValues = true)
public class Main implements Runnable {
  private static final Logger LOGGER = LoggerFactory.getLogger(Main.class);

  static {
    System.setProperty("java.util.logging.SimpleFormatter.format", "%1$tF %1$tT: %5$s %n");
  }

  // slack so scheduler jitter can't push a pickup past max
  private static final Duration PICKUP_JITTER_MARGIN = Duration.ofMillis(200);

  @Option(names = "--endpoint", description = "Problem server endpoint")
  String endpoint = "https://api.cloudkitchens.com";

  @Option(names = "--auth", description = "Authentication token (required)")
  String auth = "";

  @Option(names = "--name", description = "Problem name. Leave blank (optional)")
  String name = "";

  @Option(names = "--seed", description = "Problem seed (random if zero)")
  long seed = 0;

  @Option(names = "--rate", description = "Inverse order rate")
  Duration rate = Duration.ofMillis(500);

  @Option(names = "--min", description = "Minimum pickup time")
  Duration min = Duration.ofSeconds(4);

  @Option(names = "--max", description = "Maximum pickup time")
  Duration max = Duration.ofSeconds(8);

  @Override
  public void run() {
    try {
      Client client = new Client(endpoint, auth);
      Problem problem = client.newProblem(name, seed);

      List<Action> actions = runHarness(problem.getOrders());

      String result = client.solveProblem(problem.getTestId(), rate, min, max, actions);
      LOGGER.info("Result: {}", result);

    } catch (IOException e) {
      LOGGER.error("Execution failed: {}", e.getMessage());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      LOGGER.error("Execution interrupted: {}", e.getMessage());
    }
  }

  /**
   * Places orders at the configured rate; each pickup runs concurrently on a scheduler at a
   * random delay within [min, max] after placement. Returns the resulting action ledger.
   */
  private List<Action> runHarness(List<Order> orders) throws InterruptedException {
    Ledger ledger = new Ledger();
    Kitchen kitchen = new Kitchen(Clock.systemUTC(), ledger);
    ScheduledExecutorService pickupScheduler = Executors.newScheduledThreadPool(4);
    CountDownLatch pendingPickups = new CountDownLatch(orders.size());

    long minMicros = toMicros(min);
    long maxMicros = toMicros(max);
    // sample delays from a slightly shrunken interval. The scheduler only ever fires late,
    // never early, so this keeps actual pickups inside [min, max]
    long span = Math.max(0, maxMicros - minMicros);
    long lowerBound = minMicros + Math.min(toMicros(PICKUP_JITTER_MARGIN) / 4, span / 4);
    long upperBound = Math.max(lowerBound + 1, maxMicros - Math.min(toMicros(PICKUP_JITTER_MARGIN), span / 2));

    try {
      for (Order order : orders) {
        LOGGER.info("Received: {}", order);
        kitchen.place(order);
        long delayMicros = ThreadLocalRandom.current().nextLong(lowerBound, upperBound);
        pickupScheduler.schedule(
            () -> {
              try {
                kitchen.pickup(order.getId());
              } finally {
                pendingPickups.countDown();
              }
            },
            delayMicros,
            TimeUnit.MICROSECONDS);
        Thread.sleep(rate.toMillis());
      }

      if (!pendingPickups.await(maxMicros / 1000 + 30_000, TimeUnit.MILLISECONDS)) {
        LOGGER.warn("Timed out waiting for outstanding pickups");
      }
    } finally {
      pickupScheduler.shutdownNow();
    }
    return ledger.actions();
  }

  private static long toMicros(Duration duration) {
    return TimeUnit.NANOSECONDS.toMicros(duration.toNanos());
  }

  public static void main(String[] args) {
    new CommandLine(new Main()).execute(args);
  }
}
