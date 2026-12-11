# Payment Service with a Bloom Filter

A Spring Boot payment service where a Bloom filter (written from scratch, no Guava or other library) sits in front of the database to cut down on duplicate-check lookups.

Every payment request carries a `transactionId`, and an ID must only ever be processed once. The obvious way is to look the ID up in the database on every request, but almost every request is new, so almost every lookup comes back empty. The filter answers "have I seen this ID?" with either "definitely not" or "maybe". On "definitely not" I skip the lookup. On "maybe" I check the database, since the filter can give false positives.

The filter is only a speed-up. What actually stops duplicate payments is the unique constraint on `transaction_id`. If you took the filter out, the service would still be correct, just slower.

Built with Java 17, Spring Boot 4.2, Spring Data JPA, H2 and JUnit 5.

## Running it

You only need Java 17 or newer. The Maven wrapper downloads Maven.

```bash
./mvnw clean verify       # build + all 114 tests, about 10 seconds on my laptop
./mvnw spring-boot:run    # http://localhost:8080
```

The H2 console is at `http://localhost:8080/h2-console` (JDBC URL `jdbc:h2:mem:payments`, user `sa`, empty password). It's only meant for local use. The JaCoCo coverage report ends up in `target/site/jacoco/index.html`.

Settings in `application.properties`:

| Property | Default | |
| --- | --- | --- |
| `bloom.expected-insertions` | `1000000` | n, how many IDs the filter is sized for |
| `bloom.false-positive-rate` | `0.01` | p, the target false-positive rate at n IDs |
| `payment.gateway.delay` | `100ms` | delay of the fake gateway |
| `payment.gateway.decline-above` | `100000.00` | the fake gateway declines anything above this, so the failure path is easy to try |

## API

| Method | Path | |
| --- | --- | --- |
| `POST` | `/api/payments` | 201 new, 200 repeat of an earlier request, 409 conflict, 400 invalid |
| `GET` | `/api/payments/{transactionId}` | 200 or 404 |
| `GET` | `/api/bloom-filter/check/{transactionId}` | what the filter says about an ID |
| `GET` | `/api/bloom-filter/stats` | extra, not in the brief: filter size, fill ratio and lookup counters, so you can see how many lookups were skipped |

Request body: `transactionId` (required, up to 64 characters of `A-Z a-z 0-9 . _ : -`, chosen by the client), `amount` (at least 0.01, max 2 decimals) and `currency` (3 upper-case letters, e.g. `INR`). Errors come back as RFC 7807 `ProblemDetail` JSON.

Create a payment:

```bash
curl -i -X POST localhost:8080/api/payments -H 'Content-Type: application/json' \
  -d '{"transactionId":"TXN-1001","amount":1500.00,"currency":"INR"}'
```
```
HTTP/1.1 201
Location: /api/payments/TXN-1001

{"transactionId":"TXN-1001","amount":1500.00,"currency":"INR","status":"SUCCESS",
 "createdAt":"2026-12-11T17:02:59.783792Z","updatedAt":"2026-12-11T17:02:59.942588Z"}
```

Sending it again (here with `1500` instead of `1500.00`, which counts as the same amount) returns **200** with the same body. Nothing is charged a second time.

Same ID, different amount:

```bash
curl -X POST localhost:8080/api/payments -H 'Content-Type: application/json' \
  -d '{"transactionId":"TXN-1001","amount":99.99,"currency":"INR"}'
```
```json
{"title":"Payment conflict","status":409,
 "detail":"Transaction ID TXN-1001 was already used with a different amount or currency",
 "transactionId":"TXN-1001","reason":"DIFFERENT_REQUEST"}
```

If the first request for an ID is still being processed, the second one gets the same 409 with `"reason":"IN_PROGRESS"`.

Invalid input:

```bash
curl -X POST localhost:8080/api/payments -H 'Content-Type: application/json' \
  -d '{"transactionId":"","amount":-5,"currency":"inr"}'
```
```json
{"title":"Invalid request","status":400,"detail":"Request validation failed",
 "errors":{"amount":"must be greater than or equal to 0.01",
           "currency":"must be a 3-letter ISO 4217 code in upper case, such as INR",
           "transactionId":"may contain only letters, digits, '.', '_', ':' and '-'"}}
```

A declined payment (`"amount":250000`) still returns 201, but with `"status":"FAILED"`. `GET /api/payments/NOPE` returns a 404 in the same error format.

Checking the filter:

```bash
curl localhost:8080/api/bloom-filter/check/TXN-1001
```
```json
{"transactionId":"TXN-1001","mightContain":true,"meaning":"POSSIBLY_PRESENT"}
```

Before `TXN-1001` existed, the same call returned `false` / `DEFINITELY_ABSENT`.

After the requests above, `/api/bloom-filter/stats` shows two skipped lookups (the two new IDs) and two performed ones (the repeat and the conflicting request):

```json
{"bitSize":9585059,"hashCount":7,"approximateInsertions":2,
 "fillRatio":1.46e-6,"expectedFpp":1.4e-41,
 "lookupsSkipped":2,"lookupsPerformed":2,"falsePositives":0,"duplicatesBlocked":2,
 "lookupSkipRate":0.5}
```

`lookupSkipRate` counts every request, and a repeated ID always needs a lookup, so it can't reach 1.0 when there are repeats.

## How a payment is processed

```mermaid
flowchart LR
    A[POST /api/payments] --> B{Filter says?}
    B -- definitely absent --> C[Insert PENDING row<br/>unique transactionId]
    B -- possibly present --> D{Row in DB?}
    D -- no: false positive --> C
    D -- yes --> R[Replay stored result<br/>or 409]
    C -- duplicate key --> R
    C -- commit --> F[Add ID to filter]
    F --> E[Charge gateway<br/>mark SUCCESS or FAILED<br/>201 Created]
```

1. Ask the filter. "Definitely absent" means no lookup. "Possibly present" means look the ID up, and if there's no row it was a false positive, so carry on as new.
2. Claim the ID by inserting a `PENDING` row in its own short transaction. If two requests race, the unique constraint lets exactly one insert through. The other gets a `DataIntegrityViolationException`, and I check that it's really this constraint (by name) before treating it as a duplicate.
3. Once the insert has committed, add the ID to the filter. This happens in an `afterCommit` hook, so a rolled-back insert never ends up in the filter.
4. Call the gateway with no transaction open, so no DB connection is held while waiting on it. Then mark the payment `SUCCESS` or `FAILED`.

Code layout, all under `com.example.payment_service`: `bloomfilter` (the filter, hashing strategy and the sizing maths), `bloomfilter.hash` (Murmur3 and FNV-1a), `entity`, `repository`, `service` (payment flow, gateway, counters), `controller`, `dto`, `config` and `exception`. The `bloomfilter` packages don't import anything from Spring, so they can be tested and reused on their own.

## Sizing the filter

With n items in m bits and k hash functions, a given bit is still 0 with probability about e^(−kn/m). A false positive needs all k bits of a never-added item to be 1:

p ≈ (1 − e^(−kn/m))^k

For fixed m and n this is lowest when half the bits are set, i.e. e^(−kn/m) = 1/2, which gives

k = (m / n) · ln 2

At that k, p = (1/2)^k. Taking logs, ln p = −(m/n)(ln 2)², so

m = −n · ln p / (ln 2)²

For the assignment's numbers, n = 1,000,000 and p = 0.01:

| | |
| --- | --- |
| m | 1,000,000 × 4.605170 / 0.480453 = 9,585,058.4 → **9,585,059 bits** |
| memory | 9,585,059 / 8 = **1,198,133 bytes** (≈ 1.14 MiB, about 9.6 bits per ID) |
| k | 9.585059 × 0.693147 = 6.64 → **7** |
| actual p with k = 7 | ≈ 1.00% |

The bits are stored in a `long[]` of 149,767 words, so the real allocation is 1,198,136 bytes. A `HashSet<String>` of a million IDs would be somewhere around 100 MB (a rough estimate, I didn't measure it), so the filter is roughly 100× smaller in exchange for the 1% false positives.

These formulas are in `BloomFilterMath`, and `BloomFilterMathTest` checks the numbers above.

### More IDs than planned

Going over n never causes false negatives, because set bits stay set. The false-positive rate climbs instead, which means more lookups that find nothing. I filled a filter with m = 9,585,059 and k = 7 to different sizes and probed it with 1,000,000 IDs that were never added:

| IDs added | predicted | measured | fill ratio |
| --- | --- | --- | --- |
| 500,000 (0.5×) | 0.03% | 0.03% | 0.306 |
| 1,000,000 (1×) | 1.00% | 1.02% | 0.518 |
| 1,500,000 (1.5×) | 5.79% | 5.82% | 0.665 |
| 2,000,000 (2×) | 15.75% | 15.73% | 0.768 |
| 3,000,000 (3×) | 43.60% | 43.61% | 0.888 |
| 5,000,000 (5×) | 83.19% | 83.18% | 0.974 |

`BloomFilterAccuracyTest` asserts the 1× and 2× rows. The fill ratio is about 0.5 at the planned size, so it's a good number to watch. Once it goes past that, it's time to build a bigger filter from the database.

## Hashing

IDs are turned into bytes as UTF-8, so the same ID gives the same bits on any machine.

I use two hashes, both written by hand from their published specs and checked against reference test vectors (`Murmur3Test`, `Fnv1aTest`):

- **h₁ = Murmur3 (32-bit).** Fast, and it mixes well: flip one input bit and about half the output bits change.
- **h₂ = FNV-1a (32-bit).** Simple, and a completely different design from Murmur3, so the two values aren't related.

All k positions come from those two with double hashing (Kirsch and Mitzenmacher, 2006):

```
start = floorMod(h1, m)
step  = floorMod(h2, m), or 1 if that is 0
position_i = floorMod(start + i * step, m)    for i = 0 .. k-1
```

For example, m = 100, h₁ = 23 and h₂ = 17 give 23, 40, 57, 74, 91, 8, 25. So 7 positions cost two hash computations, and the false-positive rate stays where the formula says it should (the table above).

The filter only talks to a `HashStrategy` interface, and `DoubleHashingStrategy` is the default. Another strategy can be passed to the `BloomFilter` constructor without changing the filter.

Things that can go wrong, and what I do about them:

- **Negative indexes.** Java ints can be negative, and the usual `Math.abs(h) % m` breaks on `Integer.MIN_VALUE` because its absolute value is still negative. I use `Math.floorMod` everywhere, which always gives 0 to m−1.
- **Overflow.** h₁ and h₂ are reduced into 0..m−1 first and the rest is done in `long`, so `start + i * step` can't overflow.
- **A zero step.** If the step is 0, all 7 positions land on the same bit. That happens when h₂ is 0, but also whenever h₂ is any multiple of m (m, −m, 3m…). So I reduce h₂ first and then replace a zero step with 1, which covers all of those cases, not just h₂ = 0. With m = 9,585,059 it happens for about 448 of the 2³² possible h₂ values, so it's rare, and when it does happen that ID still gets 7 distinct (neighbouring) bits.

`HashStrategyTest` covers these: `Integer.MIN_VALUE` and `Long.MIN_VALUE` inputs, h₂ = 0, m, −m and 3m, and a chi-square check that 100,000 IDs spread evenly over 1,000 buckets. The position calculation is its own method (`indexesFrom`), so the tests can pass in exact h₁/h₂ values.

Why not `String.hashCode()`? It's a weak polynomial hash: IDs that differ only in the last character (`TXN-1001`, `TXN-1002`) get values that are very close, so their bits cluster. It also only gives one number. Why not SHA-256? It spreads well but it's much slower, and a Bloom filter doesn't need protection against attackers.

## Complexity

- `add` and `mightContain` are O(k + L), where L is the ID length (for hashing). `mightContain` stops at the first 0 bit, so absent IDs are usually faster.
- Space is O(m) bits, independent of ID length. About 9.6 bits per ID at 1%.
- `fillRatio()` is O(1). I keep a counter that goes up whenever a bit flips from 0 to 1, instead of scanning the array.

A bigger m means fewer false positives and more memory. More IDs than planned means more false positives. k has a best value of (m/n) ln 2: too small and the bits are underused, too big and the filter fills up too fast, and each extra hash is extra work per call. I cap k at 30.

## Thread safety

Many request threads write to the filter at the same time, so this mattered from the start.

**Inside the filter.** Setting a bit means OR-ing a mask into one `long` of the array. Done as a plain read-modify-write, two threads that set different bits in the same `long` can both read the old value, and whichever writes last wipes out the other's bit. A lost bit is a false negative, which a Bloom filter must never give. `java.util.BitSet` has exactly this problem (its Javadoc says to synchronize it yourself), which is why I didn't use it.

I set each bit with a single atomic OR instead:

```java
private static final VarHandle WORDS = MethodHandles.arrayElementVarHandle(long[].class);

long previous = (long) WORDS.getAndBitwiseOr(words, position >>> 6, mask);   // add
long word     = (long) WORDS.getAcquire(words, position >>> 6);              // lookup
```

`getAndBitwiseOr` does the read, OR and write as one atomic operation, so no update is lost, with no lock and no retry loop. It also returns the old value, which tells me whether the bit was new (that's how the set-bit counter stays exact). Lookups use `getAcquire`, so once an add has finished, lookups after it will see its bits. Counters are `LongAdder`s.

The alternatives I considered were `synchronized` around a `BitSet` (correct, but every add and lookup queues on one lock) and `AtomicLongArray` with a compare-and-set loop (correct, but it can spin under contention). The atomic OR is simpler than both.

A lookup that runs at the exact same moment as an add for the same ID may not see the new bits yet and answer "absent". That's fine: the request skips one lookup and the unique constraint still blocks the duplicate insert.

**Between requests.** Two identical requests can both get past the filter at once. The filter can't prevent that and doesn't try to. The unique constraint does: one `INSERT` succeeds, and the other request gets the winner's result (or a 409). Only the winner calls the gateway.

How I tested it:

- `BloomFilterConcurrencyTest`: 16 threads add 100,000 IDs each at the same instant, and afterwards none are missing.
- `PaymentConcurrencyTest`: 100 threads send the same ID at the same instant, repeated 20 times. Every run ends with exactly one SUCCESS, one row and one gateway call.
- To make sure that test can actually fail, I ran it once with the unique constraint removed. It failed in 18 of the 20 repetitions, with up to 9 rows for one ID.

## Running more than one instance

Right now the filter is in memory in one JVM. With several instances behind a load balancer, each one only knows the IDs it inserted itself. That's still correct (instance B doesn't know an ID from instance A, skips the lookup, hits the unique constraint and returns the stored result), but you lose some of the speed-up.

| Option | How | Cost per check | |
| --- | --- | --- | --- |
| 1. One filter per instance (current) | nothing shared | in-process | each instance knows only its own IDs; safe because of the DB constraint |
| 2. Per-instance filters kept in sync | each instance publishes committed IDs (Redis pub/sub or Kafka), the others add them; load from the DB on startup | in-process | a late or missed message just costs one extra lookup |
| 3. Shared Redis bitmap | `SETBIT`/`GETBIT` on one key with my own hashing, k commands pipelined | one network round trip | everyone sees the same bits; if Redis is down, fall back to DB lookups |
| 4. RedisBloom (`BF.ADD`) | Redis does the hashing | one network round trip | not "from scratch", so out for this assignment |

I'd pick option 2. The reason for the filter is to avoid a network round trip before a DB lookup, and options 3 and 4 replace it with a round trip to Redis. That's still cheaper than the database, but in-process is cheaper again, and eventual consistency is fine here because the database constraint already guarantees correctness. Option 3 would be the better choice if instances are very short-lived (aggressive autoscaling), because then loading every new instance from the database gets too slow.

## Decisions and assumptions

- The client generates `transactionId` and it identifies exactly one payment. Sending it again is a retry of that payment, never a new one, so it works as an idempotency key.
- A repeat is detected by comparing a SHA-256 hash of the normalised amount and currency (`1500` = `1500.00`, `inr` = `INR`). Same ID with a different amount or currency → 409 `DIFFERENT_REQUEST`.
- A FAILED payment is final. Resending the ID returns the stored FAILED result. To retry, the client uses a new ID. Otherwise two retries could both end up charging.
- If the first request is still `PENDING`, the second gets 409 `IN_PROGRESS`.
- A declined payment returns 201 with `status: FAILED`, because a payment record was created.
- The filter contains every ID that has a committed row, whatever its status.
- `add(null)` throws `IllegalArgumentException` and `mightContain(null)` returns `false`. The empty string is a normal value. The API rejects both before they get that far anyway.
- Money is `BigDecimal` with 2 decimals. More decimals are rejected, not rounded.
- There's no real payment gateway. `FakePaymentGateway` adds a delay and declines large amounts. It still receives the `transactionId`, which a real gateway would use as its idempotency key.
- H2 in memory is for local use only. In production this would be PostgreSQL or similar, and the unique constraint behaves the same.

## Tests

```bash
./mvnw clean verify                          # everything, plus the coverage report
./mvnw test -Dtest=PaymentConcurrencyTest    # just the 100-thread race
```

114 tests. JaCoCo line coverage on the last run was 96.9% overall, 100% for the `bloomfilter` packages.

The cases the assignment asks for:

| Case | Test |
| --- | --- |
| Add a transaction ID | `BloomFilterTest.addTransactionId` |
| Search an inserted ID | `BloomFilterTest.searchInsertedId` |
| Search an absent ID | `BloomFilterTest.searchAbsentId` |
| Same ID inserted many times | `BloomFilterTest.sameIdManyTimes` |
| Search null | `BloomFilterTest.nullHandling` |
| Search empty string | `BloomFilterTest.emptyString` |
| Multiple transactions stay detectable | `BloomFilterTest.noFalseNegatives` (100,000 IDs) |
| False positives are possible | `BloomFilterTest.falsePositivesArePossible` |
| Duplicate payment | `PaymentServiceTest.duplicateIsReplayed`, `PaymentIntegrationTest` |
| Concurrent requests | `PaymentConcurrencyTest.sameIdConcurrently` (100 threads × 20) |

Other test classes: `Murmur3Test` and `Fnv1aTest` (reference vectors), `HashStrategyTest` (ranges, negative values, zero step, spread), `BloomFilterMathTest` (the sizing numbers), `BloomFilterAccuracyTest` (measured false-positive rate at 1× and 2×, tagged `slow`), `BloomFilterConcurrencyTest`, `PaymentServiceTest` (every path through the service, including a check that the DB lookup really is skipped for a new ID), `PaymentControllerTest` (status codes and error bodies) and `PaymentIntegrationTest` (the whole flow over HTTP against H2).
