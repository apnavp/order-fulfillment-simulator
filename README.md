# README

Author: Apnav Poptani

## How to run

The `Dockerfile` defines a self-contained Java/Gradle reference environment.
Build and run the program using [Docker](https://docs.docker.com/get-started/get-docker/):
```
$ docker build -t challenge .
$ docker run --rm -it challenge --auth=<token>
```

If java `25` or later is installed locally, run the program directly for convenience:
```
$ ./gradlew run --args="--auth=<token>"
```

## Design

`kitchen.Kitchen` is the fulfillment system. All storage state sits behind a single lock and the
critical sections are short, so any thread can call place and pickup concurrently. It is not tied
to the harness in any way. `kitchen.Ledger` collects the actions with strictly increasing
microsecond timestamps and prints each one as it happens. `Main` is the harness: the main thread
places an order every `rate` ms, and each pickup is scheduled on a thread pool at a random delay
inside the pickup interval, so placements and pickups actually interleave.

Freshness is tracked in microseconds. An order decays at 1x at its ideal temperature and 2x
otherwise, so while it stays put its expiry instant is a fixed number. That is the trick that
makes eviction cheap: shelf orders live in a TreeSet sorted by expiry, and the discard victim is
just the first element. Move candidates (hot/cold orders stranded on the shelf) come from two
smaller TreeSets kept the same way. Everything is O(log n) in the shelf size, which satisfies the
better-than-linear requirement for discards.

## Why use a TreeSet?

TreeSet is better because it allows you to search for any random item instantly and loop through 
all elements in perfect sorted order. A min-heap cannot do this, as it only lets you see the single 
smallest item and is otherwise unsorted.

## Discard criteria

When the shelf is full and nothing can be moved off it, I discard the shelf order with the
earliest projected expiry, i.e. the least remaining useful life after accounting for the 2x decay
that hot/cold orders suffer on the shelf.

The point of storage is keeping food fresh until the courier shows up, so the order to sacrifice
is the one least likely to make it. Often the soonest-to-expire order is already dead, and
discarding it costs literally nothing since it would be discarded at pickup anyway. Discarding by
price instead would sometimes throw away food that was guaranteed to be delivered fresh while
keeping an order that expires before its pickup, which is a worse outcome both for waste and (when
prices are in a similar range) for revenue. A price-weighted score would only start to win if
prices varied wildly, and it would complicate the data structure for little gain.

## Notes on ambiguous points

- expired orders are removed lazily, at pickup or eviction time. No background sweeper; an
  expired shelf order is the first eviction victim anyway since its expiry is in the past
- moves happen only when a placement finds the shelf full, not opportunistically
- if both a heater move and a cooler move are possible, the order closer to expiry moves
- pickup of an order that's no longer there (evicted earlier) does nothing and logs nothing
- ledger timestamps are unix micros, bumped by 1us on collision so e.g. a discard and the place
  that needed the room can't appear reordered
- an order counts as expired when remaining freshness hits zero at microsecond resolution
- pickup delays are sampled from a slightly shrunken interval so scheduler jitter can't land a
  pickup outside [min, max]
