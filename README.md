# Payment Service with a Bloom Filter

## 1. Overview

This is a small Spring Boot payment service. Every payment request comes with a `transactionId`, and the service has to make sure one ID is only ever processed once. Normally that means a database lookup on every request. To avoid most of those lookups I wrote a Bloom filter from scratch (no Guava or any other library) and put it in front of the database.

How it works in short:

- The filter answers "have I seen this ID before?" with either "definitely not" or "maybe".
- On "definitely not" the service skips the database lookup and goes straight to inserting the payment.
- On "maybe" it checks the database, because the filter can be wrong in that direction (a false positive).
- The unique constraint on `transaction_id` in the database is what really stops duplicates. The filter is only there to make things faster. If it were removed, the service would still be correct, just slower.

What I'm happy with: a new ID never needs a lookup, a repeated ID gets the old result back without charging again, and the filter never forgets an ID it was given, even when 100 requests for the same ID arrive at the same moment. The tests for these are listed in [section 11](#11-testing).

## 2. Quick start

You need Java 17 or newer. Maven isn't needed, the wrapper downloads it.

```bash
./mvnw clean verify          # builds and runs all 114 tests, takes about 10 seconds
./mvnw spring-boot:run       # starts on http://localhost:8080
```

Other useful things:

- H2 console: `http://localhost:8080/h2-console` (JDBC URL `jdbc:h2:mem:payments`, user `sa`, no password)
- Coverage report: `target/site/jacoco/index.html` after `./mvnw verify`

Settings in `application.properties`:

| Property | Default | What it does |
| --- | --- | --- |
| `bloom.expected-insertions` | `1000000` | How many IDs the filter is sized for (n) |
| `bloom.false-positive-rate` | `0.01` | Target false-positive rate at n IDs (p) |
| `payment.gateway.delay` | `100ms` | Delay of the fake payment gateway |
| `payment.gateway.decline-above` | `100000.00` | The fake gateway declines amounts above this, so the failure path is easy to try |

## 3. API

Errors all come back in the same shape (RFC 7807 `ProblemDetail`: `title`, `status`, `detail` and sometimes extra fields).

| Method | Path | Responses |
| --- | --- | --- |
| `POST` | `/api/payments` | 201 new payment, 200 same request sent again, 409 ID reused with a different body or still in progress, 400 invalid input |
| `GET` | `/api/payments/{transactionId}` | 200 or 404 |
| `GET` | `/api/bloom-filter/check/{transactionId}` | 200 with `{ transactionId, mightContain, meaning }` |
| `GET` | `/api/bloom-filter/stats` | 200 with filter size, fill ratio, estimated false-positive rate and the lookup counters |

The request body for `POST /api/payments` has three fields:

- `transactionId`: required, up to 64 characters from `A-Z a-z 0-9 . _ : -`. The client makes it up.
- `amount`: required, at least `0.01`, at most 2 decimal places.
- `currency`: required, 3 upper-case letters like `INR`.

### New payment (201)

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

### Same request again (200)

```bash
curl -X POST localhost:8080/api/payments -H 'Content-Type: application/json' \
  -d '{"transactionId":"TXN-1001","amount":1500,"currency":"INR"}'
```
```json
{"transactionId":"TXN-1001","amount":1500.00,"currency":"INR","status":"SUCCESS",
 "createdAt":"2026-12-11T17:02:59.783792Z","updatedAt":"2026-12-11T17:02:59.942588Z"}
```

I sent `1500` this time instead of `1500.00`, and it still counts as the same request. The old payment is returned as it was, nothing is charged again.

### Same ID, different amount (409)

```bash
curl -X POST localhost:8080/api/payments -H 'Content-Type: application/json' \
  -d '{"transactionId":"TXN-1001","amount":99.99,"currency":"INR"}'
```
```json
{"title":"Payment conflict","status":409,
 "detail":"Transaction ID TXN-1001 was already used with a different amount or currency",
 "transactionId":"TXN-1001","reason":"DIFFERENT_REQUEST"}
```

If the first request with that ID is still being processed, you get a 409 as well, with `"reason":"IN_PROGRESS"`.

### Invalid input (400)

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

### Declined payment (201 with status FAILED)

```bash
curl -X POST localhost:8080/api/payments -H 'Content-Type: application/json' \
  -d '{"transactionId":"TXN-BIG","amount":250000,"currency":"INR"}'
```
```json
{"transactionId":"TXN-BIG","amount":250000.00,"currency":"INR","status":"FAILED",
 "createdAt":"2026-12-11T17:03:00.111393Z","updatedAt":"2026-12-11T17:03:00.215935Z"}
```

### Payment not found (404)

```bash
curl localhost:8080/api/payments/NOPE
```
```json
{"title":"Payment not found","status":404,
 "detail":"No payment found for transaction ID NOPE","transactionId":"NOPE"}
```

### Asking the Bloom filter directly

```bash
curl localhost:8080/api/bloom-filter/check/TXN-1001
```
```json
{"transactionId":"TXN-1001","mightContain":true,"meaning":"POSSIBLY_PRESENT"}
```

Before `TXN-1001` was created, the same call gave `"mightContain":false,"meaning":"DEFINITELY_ABSENT"`.

### Filter stats

This is the output after the example requests above (`TXN-1001` created, repeated and rejected once, then `TXN-BIG` created):

```bash
curl localhost:8080/api/bloom-filter/stats
```
```json
{"bitSize":9585059,"hashCount":7,"approximateInsertions":2,
 "fillRatio":1.46e-6,"expectedFpp":1.4e-41,
 "lookupsSkipped":2,"lookupsPerformed":2,"falsePositives":0,"duplicatesBlocked":2,
 "lookupSkipRate":0.5}
```

`lookupSkipRate` is skipped lookups divided by all lookups, and repeated IDs always need a lookup, so it never reaches 1.0 when there are repeats. Here the two new IDs skipped it, and the two lookups were for the repeat and the conflicting request.

## 4. Architecture

Packages (all under `com.example.payment_service`):

- `bloomfilter`: `BloomFilter`, `HashStrategy`, `DoubleHashingStrategy`, `BloomFilterMath`
- `bloomfilter.hash`: `Murmur3` and `Fnv1a`, both written by hand
- `entity`: `Payment` and `PaymentStatus`. The table has a named unique constraint on `transaction_id`.
- `repository`: `PaymentRepository`
- `service`: `PaymentService`, `PaymentGateway`, `FakePaymentGateway`, `BloomFilterMetrics`, `PaymentResult`
- `controller`: `PaymentController` and `BloomFilterController`
- `dto`: the request and response records, with validation on the request
- `config`: builds the filter bean from the `bloom.*` properties
- `exception`: `GlobalExceptionHandler` and the two exceptions it handles

One rule I stuck to: the `bloomfilter` package doesn't import anything from Spring. That keeps it easy to test on its own and reuse somewhere else.

### What happens on a payment request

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

1. Ask the filter. If it says "definitely absent", skip the lookup. If it says "possibly present", look the ID up. No row means it was a false positive and the request carries on as a new one.
2. Claim the ID by inserting a `PENDING` row in its own short transaction. If two requests race, the unique constraint lets one insert win. The other gets a `DataIntegrityViolationException` and falls back to replay or 409.
3. Once that insert has committed, add the ID to the filter (in an `afterCommit` hook). This way an insert that rolled back can never end up in the filter.
4. Call the gateway with no transaction open, so no database connection is held during a slow call. Then mark the payment `SUCCESS` or `FAILED`.

## 5. Bloom filter math

### The formulas

After adding n items to m bits using k hash functions, the chance that one particular bit is still 0 is about e^(−kn/m). A false positive happens when all k bits of an item that was never added are 1, so:

p ≈ (1 − e^(−kn/m))^k

For fixed m and n, this is smallest when half the bits are set (e^(−kn/m) = 1/2). Solving that for k gives:

k = (m / n) · ln 2

Putting that k back in gives p = (1/2)^k, which after taking logs becomes ln p = −(m/n)(ln 2)², so:

m = −n · ln p / (ln 2)²

They're in `BloomFilterMath` (`optimalBits`, `optimalHashes`, `falsePositiveRate`) and `BloomFilterMathTest` checks them.

### The numbers for n = 1,000,000 and p = 0.01

- ln 0.01 = −4.605170 and (ln 2)² = 0.480453
- m = 1,000,000 × 4.605170 / 0.480453 = 9,585,058.4, rounded up to **9,585,059 bits**
- That's 9,585,059 / 8 = **1,198,133 bytes**, about 1.14 MiB, or roughly 9.6 bits per ID
- k = 9.585059 × 0.693147 = 6.64, rounded to **7**
- With k = 7 the real false-positive rate comes out at about 1.00%

The bit array is a `long[]` with 149,767 entries, so it really takes 1,198,136 bytes (it rounds up to whole 64-bit words).

For comparison, a `HashSet<String>` holding a million IDs would take something like 100 MB. That's a rough guess, I didn't measure it. Either way the filter is about 100 times smaller, and the price is the 1% false positives.

### What happens when there are more than n IDs

Going over the planned size never gives false negatives, because bits that were set stay set. What gets worse is the false-positive rate, so more lookups that find nothing. I filled a real filter (m = 9,585,059, k = 7) to different sizes and probed it with 1,000,000 IDs that were never added:

| IDs added | Predicted | Measured | Fill ratio |
| --- | --- | --- | --- |
| 0.5 × n (500,000) | 0.03% | 0.03% | 0.306 |
| 1.0 × n (1,000,000) | 1.00% | 1.02% | 0.518 |
| 1.5 × n (1,500,000) | 5.79% | 5.82% | 0.665 |
| 2.0 × n (2,000,000) | 15.75% | 15.73% | 0.768 |
| 3.0 × n (3,000,000) | 43.60% | 43.61% | 0.888 |
| 5.0 × n (5,000,000) | 83.19% | 83.18% | 0.974 |

The measured numbers match the formula well. I measured all of these with a throwaway program. `BloomFilterAccuracyTest` repeats the 1× and 2× rows as real tests.

The fill ratio is a good warning sign: it's around 0.5 when the filter is full to its planned size. If it climbs past that, the fix is to build a bigger filter from the database.

## 6. Hashing strategy

I used the Strategy design pattern for `HashStrategy`, to make the project extensible, as different strategies can be introduced in future. `BloomFilter` only knows the `HashStrategy` interface. `DoubleHashingStrategy` is the default, and you can pass a different one to the `BloomFilter` constructor without touching the filter itself.

Strings are turned into bytes with UTF-8 (never the platform default), so the same ID always gives the same bits on any machine.

### Two hashes, combined with double hashing

- h₁ comes from Murmur3 (32-bit). It's fast and mixes well: changing one input bit changes about half the output bits.
- h₂ comes from FNV-1a (32-bit). It's simple, and being a completely different algorithm it doesn't share any pattern with Murmur3.

I wrote both from their public specs, with no hashing library. The tests check them against published reference values (`Murmur3Test`, `Fnv1aTest`).

Double hashing (Kirsch and Mitzenmacher, 2006) makes all k positions out of those two numbers:

```
start = floorMod(h1, m)
step  = floorMod(h2, m), or 1 if that is 0
position_i = floorMod(start + i × step, m)      for i = 0 .. k−1
```

With m = 100, h₁ = 23 and h₂ = 17 the positions are 23, 40, 57, 74, 91, 8, 25. So two hashes give k positions, and the accuracy is almost the same as with k separate hashes. The measured false-positive rates in section 5 show that.

### Edge cases

- Negative numbers. Hashes are Java ints and can be negative. `Math.abs(h) % m` is a known trap because `Math.abs(Integer.MIN_VALUE)` is still negative. I use `Math.floorMod` everywhere, which always lands in 0 to m−1. There's a test with `Integer.MIN_VALUE` and `Long.MIN_VALUE`.
- Overflow. After reducing h₁ and h₂ to the range 0 to m−1, the arithmetic is done in `long`, so `start + i × step` can't overflow.
- A zero step. See the next part.

### How do I make sure h₂ doesn't put all 7 bits in the same place?

I don't stop h₂ from being 0, because FNV-1a can return 0 for some input. What I make sure of is that the step actually used is never 0 (`DoubleHashingStrategy.indexesFrom`):

```java
long start = Math.floorMod(h1, (long) m);
long step  = Math.floorMod(h2, (long) m);   // brings h2 into the range 0 .. m-1
if (step == 0) {
    step = 1;                               // never allow a zero step
}
// position_i = floorMod(start + i * step, m)
```

The problem isn't only h₂ = 0. All k positions land on one bit whenever `step mod m` is 0. With m = 100 and start = 23:

| h₂ | step after `floorMod(h2, m)` | the 7 positions |
| --- | --- | --- |
| 17 | 17 | 23, 40, 57, 74, 91, 8, 25 (all different) |
| 0 | 0, so it becomes 1 | 23, 24, 25, 26, 27, 28, 29 |
| 200 (a multiple of m) | 0, so it becomes 1 | 23, 24, 25, 26, 27, 28, 29 |
| −100 | 0, so it becomes 1 | 23, 24, 25, 26, 27, 28, 29 |

A simple `if (h2 == 0) h2 = 1` would only fix the second row. Reducing first and then checking catches all of them. With m = 9,585,059 about 448 different 32-bit values of h₂ end up with a zero step, so it's rare but it can happen. When it does, that one ID gets 7 neighbouring bits instead of 7 spread-out ones. They are still 7 different bits, and it affects around 1 ID in 9.6 million, so the overall false-positive rate doesn't change.

`HashStrategyTest.stepGuard` tests it with h₂ = 0, m, −m and 3m and checks that all 7 positions differ. That's possible because the position calculation is its own method, `indexesFrom(h1, h2, k, m)`, so the test can pass those values straight in instead of looking for a string that happens to hash to them.

### Why not `String.hashCode()` or SHA-256?

- `String.hashCode()` is a weak polynomial hash. IDs that only differ in the last character (`TXN-1001`, `TXN-1002`) get hashes that differ by a tiny amount, so their bits end up close together. It's also just one 32-bit number.
- SHA-256 spreads very well, but it's a cryptographic hash and a lot slower than Murmur3. A Bloom filter needs speed and good spread, not protection against attackers, so I didn't see a reason to pay for it.

`HashStrategyTest` also checks the spread with a chi-square test: 100,000 IDs with 7 positions each, spread over 1,000 buckets, stays within the normal range.

## 7. Complexity

- `add(id)` is O(k + L): hash the ID (L is its length), then set k bits.
- `mightContain(id)` is O(k + L) at worst. It stops at the first bit that's 0, so IDs that aren't in the filter are usually quicker.
- Space is O(m) bits, whatever the length of the IDs. About 9.6 bits per ID at 1%.
- `fillRatio()` is O(1). The filter keeps a counter of set bits and updates it whenever a bit flips from 0 to 1, so it never has to scan the array.

How the parameters matter:

- A bigger m (for the same n) means fewer false positives and more memory.
- More IDs than planned means a fuller filter and more false positives (the table in section 5).
- k has a sweet spot at (m/n) ln 2. Too few hashes and the bits are underused, too many and the filter fills up fast. k also decides how much work each operation does, which is why I capped it at 30.

## 8. Thread safety

### The race inside the filter

Setting bit 70 means changing `long` number 1 (70 / 64) to `word | (1L << 6)`. If that's done as a normal read, modify, write, two threads can both read the old word, each set their own bit, and the second write wipes out the first one's bit. That's a lost bit, which means a false negative, and a Bloom filter must never do that.

### What I did: one atomic OR per bit

```java
private static final VarHandle WORDS = MethodHandles.arrayElementVarHandle(long[].class);

long previous = (long) WORDS.getAndBitwiseOr(words, position >>> 6, mask);   // add
long word     = (long) WORDS.getAcquire(words, position >>> 6);              // lookup
```

- `getAndBitwiseOr` does the read, the OR and the write as one atomic step. No lock and no retry loop, and no lost updates. It also returns the old value, which is how I know whether the bit was already set and can keep the set-bit counter right.
- `getAcquire` makes sure a lookup sees bits set by other threads.
- The counters are `LongAdder`s, which hold up well when many threads update them.
- Lookups never wait for anything.

I looked at two other options. `synchronized` methods would be correct, but every add and lookup would queue behind one lock. `AtomicLongArray` with a compare-and-swap loop is also correct, but it may have to retry under load. The atomic OR was the simplest one without either problem.

A lookup that runs at the same moment as an add might not see the new bits yet and say "absent". That's harmless: the service skips one lookup, and the unique constraint still stops the duplicate insert. Correctness never depends on the filter.

### Why not `java.util.BitSet`?

Because `BitSet` is not thread-safe and the bit array I use is. The filter gets written to by many request threads at once, so this decided it.

| | `java.util.BitSet` | my bit array (`long[]` + `VarHandle`) |
| --- | --- | --- |
| Storage | a `long[]` inside | a `long[]` too |
| Setting a bit | `words[i] \|= mask`, which is three steps (read, OR, write) | `getAndBitwiseOr`, one atomic step |
| Two threads setting different bits in the same 64-bit word | can overwrite each other, so a bit is lost | both bits always get set |
| Other threads seeing the write | not guaranteed | guaranteed (`getAcquire` on reads) |
| Thread-safe? | no, its Javadoc says to synchronize it yourself | yes, and there's a test for it |

It's easy to trigger the problem. Bits 3 and 40 sit in the same `long`. If two threads both read the old word and each write back their own bit, one of the bits is lost. For a Bloom filter that means an ID that was added can later show up as "definitely absent". I also tried it quickly with 16 threads setting different bits of one shared `BitSet`, and bits were missing every time.

You could make `BitSet` safe by wrapping every call in `synchronized`, but then every add and lookup from every request waits on a single lock. The `long[]` with an atomic OR is just as correct without the lock. `BloomFilterConcurrencyTest` covers it: 16 threads adding 100,000 IDs each at the same instant lose nothing.

### The race between requests

Two identical requests can both get past the filter at the same time. The filter can't stop that and isn't meant to. The unique constraint does: only one `INSERT` works, and the other request gets the winner's result back (or a 409). Only the request that won the insert calls the gateway.

### How I checked it

- `BloomFilterConcurrencyTest`: 16 threads add 100,000 IDs each at once, and no ID is missing afterwards.
- `PaymentConcurrencyTest`: 100 threads send the same ID at once, repeated 20 times. Every time there's one SUCCESS, one row and one gateway call.
- I also tried the same test with the unique constraint removed, to make sure the test really catches the problem. It failed in 18 of the 20 repetitions, with up to 9 rows for the same ID.

## 9. Distributed design

Right now the filter lives in memory inside one JVM. With several instances behind a load balancer, each instance only knows the IDs it inserted itself. It still works correctly: an ID inserted on instance A looks "absent" to instance B, so B skips the lookup, its insert hits the unique constraint, and it returns the stored result. All it costs is some of the speed-up.

Options to get that speed-up back:

| Option | How | Cost of a check | Notes |
| --- | --- | --- | --- |
| 1. Own filter per instance (what I have now) | Nothing shared | in-process, nanoseconds | Each instance only knows its own IDs. Safe because of the DB constraint. |
| 2. Own filters, kept in sync | Each instance publishes committed IDs (Redis pub/sub or Kafka) and the others add them. Load from the DB at startup. | in-process, nanoseconds | A late or missed message just means one extra lookup. |
| 3. One shared Redis bitmap | `SETBIT` and `GETBIT` on one key, with my own hashing and the k commands pipelined | one network round trip | Everyone sees the same bits. If Redis is down, fall back to DB lookups. |
| 4. RedisBloom module (`BF.ADD`) | Redis does the hashing | one network round trip | Not "from scratch", so I left it out. |

I'd go with option 2. The whole point of the filter is to avoid a network round trip before a database lookup, and options 3 and 4 just swap that for a round trip to Redis, which gives away much of the benefit. With option 2 every check stays in process, and eventual consistency is fine because the database constraint already protects correctness. Option 3 would make more sense if instances come and go very quickly (autoscaling every few minutes), because loading a fresh instance from the database would take too long.

## 10. Design decisions and assumptions

- The client makes up the `transactionId`, and it identifies one payment. Sending it again means "retry that payment", never "make a new one". It works like an idempotency key.
- A request counts as a repeat when amount and currency match the stored payment. I compare a SHA-256 hash of the cleaned-up body, so `1500` equals `1500.00` and `inr` equals `INR`. The transaction ID isn't in the hash because both requests already have the same one. A different amount or currency under the same ID is a 409 (`DIFFERENT_REQUEST`).
- A FAILED payment is final. Sending the same ID again returns the stored FAILED result, and to try again the client has to use a new ID. This keeps "one ID, one outcome" and stops two retries from both charging.
- If the first request is still `PENDING`, the second one gets a 409 (`IN_PROGRESS`) and should retry later.
- A declined payment still returns 201 with `status: FAILED`. The payment record was created, and the status tells the result.
- The filter holds every ID that has a committed row, whatever its final status. So it means "a row exists for this ID".
- The ID is added to the filter only after the insert commits (`afterCommit`), so it never gets in for an insert that rolled back.
- `add(null)` throws `IllegalArgumentException`. `mightContain(null)` returns `false`, since null is never added. The empty string is treated as a normal value. The API already rejects both before they reach the filter.
- Money is `BigDecimal` with 2 decimals. More than 2 decimals gets rejected, it's never rounded.
- There's no real payment gateway. `FakePaymentGateway` only simulates a delay and declines big amounts. The gateway interface gets the `transactionId`, which a real gateway would use as its own idempotency key.
- H2 in memory is just for local use. In production it would be something like PostgreSQL, and the unique constraint works the same way.
- The filter starts empty when the app starts. With in-memory H2 the database is empty then too, so nothing is lost. With a real database, IDs from before the restart would look "absent" until they're seen again. That's still correct, only slower. Loading the IDs from the database at startup would fix it, but I haven't built that.

## 11. Testing

```bash
./mvnw clean verify                     # all 114 tests, plus the coverage report
./mvnw test -Dtest=PaymentConcurrencyTest
```

Line coverage from JaCoCo is 96.9% overall, 100% for `bloomfilter` and `bloomfilter.hash`, and 96.5% for `service`.

### The required cases and where they are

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
| Duplicate payment rejected | `PaymentServiceTest.duplicateIsReplayed` and `PaymentIntegrationTest` |
| Concurrent requests stay unique | `PaymentConcurrencyTest.sameIdConcurrently` (100 threads, 20 repetitions) |

### All the test classes

| Class | Tests | What it covers |
| --- | --- | --- |
| `Murmur3Test`, `Fnv1aTest` | 21 | The hand-written hashes against published reference values |
| `HashStrategyTest` | 17 | k positions in range, no negative index, zero-step guard, chi-square spread, UTF-8 |
| `BloomFilterTest` | 24 | The required cases, sizing, bad arguments |
| `BloomFilterMathTest` | 4 | 9,585,059 bits, k = 7, 1,198,133 bytes, and the 1% and 15.7% predictions |
| `BloomFilterAccuracyTest` (tagged `slow`) | 2 | Measured false-positive rate at 1× and 2× capacity |
| `BloomFilterConcurrencyTest` | 2 | No lost bits with 16 threads |
| `PaymentServiceTest` | 10 | Every path of the payment flow, including "the filter skipped the DB lookup" (`verify(repo, never())`) |
| `PaymentConcurrencyTest` | 21 | The same-ID race and many different IDs at once, against the real database |
| `PaymentControllerTest` | 11 | Every status code and error shape |
| `PaymentIntegrationTest` | 1 | The whole flow over HTTP with H2 and the real filter |
| `PaymentServiceApplicationTests` | 1 | The app starts |
