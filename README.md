# AMC Renewal Revenue Engine

A free, local tool for annual-maintenance-contract firms that **derives every contract's promised visit schedule** from its plan, keeps an **append-only visit register**, proves **visits delivered against visits promised**, and runs a **renewal pipeline** with WhatsApp and SMS nudges that are *prepared, never sent*.

Part of [Open MSME](https://sreenivas-sadhu-prabhakara.github.io/openmsme/) — open-source tools for micro and small businesses in India and the Philippines. Explainer: <https://sreenivas-sadhu-prabhakara.github.io/amc-renewal-revenue-engine/>

## What it does

An AMC firm loses renewals twice: the end dates live in a diary, so the call comes late; and when the customer asks how many visits were actually done, nobody can answer. This tool:

- **Derives the schedule, never stores it.** Promised visits come out of the start date and the plan each time they are shown, so correcting a mistyped date moves the dates instead of leaving a stale list behind.
- **Snapshots what was promised at signing.** A later change to the plan can move dates but **cannot reduce the number of visits owed**. If the corrected plan generates fewer, the difference is reported as a shortfall.
- **Keeps an append-only register.** No edit path, no delete path, no back-dating. A correction is a new line naming the one it replaces; the original stays visible and marked superseded. The recording time is the machine clock; the asserted visit date is a separate, labelled field. A missed visit stays missed.
- **Counts promised against delivered honestly.** Three of four is a shortfall the customer can claim on, and it is shown that way — on the contract, in the pipeline, and in the renewal message.
- **Separates "nothing recorded" from "nothing due".** A contract with an empty register and visits past their window is listed on the front page as exactly that. An empty calendar day means no visit was scheduled, never "all clear".
- **Prepares nudges, sends nothing.** At your renewal windows it writes the message — delivery position and shortfall included — and gives you a `wa.me` or `sms:` link to tap. It reads "prepared, not sent" until you confirm you sent it.
- **Shows a visit-due calendar** across every contract, and a **renewal pipeline** with the evidence behind each position: days to expiry, delivered against promised, last provable contact.
- **Exports the proof** as CSV: every promised visit, its status, and the register lines behind it, superseded ones included.

## Who it's for

AMC operators running **50 to 2000 contracts** — aircon and HVAC firms, RO and water-treatment companies, lift maintainers, DG-set servicers — in India and the Philippines. One owner, a handful of technicians, one machine.

## The named rules it implements

There is no statute behind an AMC visit cadence — it is a commercial promise. Everything below is calendar arithmetic (stated so it can be argued with) or a setting you own.

| Rule | Source |
| --- | --- |
| Visit *i* is due on `start + (i−1) × interval` months, always counted from the start date | This tool's rule, stated and tested ([`Schedule.java`](src/main/java/openmsme/amc/domain/Schedule.java)) |
| A short month clamps the day and the anchor day returns: 31 Jan → 28 Feb → **31** Mar | `java.time.LocalDate.plusMonths` semantics, applied from the start date rather than chained |
| Cover runs to `start + term` months minus one day; a visit is scheduled while its due date is on or before that | This tool's rule, tested |
| A term shorter than one interval still promises the visit due on the start date | This tool's rule, tested |
| An interval that does not divide the term leaves a reported tail of uncovered days | This tool's rule, tested |
| Recording window = *grace* days after the due date, capped at the next visit and at the last day of cover | This tool's rule; **grace is user-editable**, default 7 days |
| Renewal windows at 30 / 15 / 7 days before expiry | **User-editable parameters**, not constants. These defaults are a common rhythm, nothing more |
| Outstanding visits **do not** carry over into a renewal; they stay on the contract that promised them | This tool's rule, stated in the UI and tested ([`Registry.renew`](src/main/java/openmsme/amc/domain/Registry.java)) |
| Per-visit price = amount ÷ promised visits, **rounded half up** (a display figure) | This tool's rule, tested |
| Shortfall value = exact allocation of the amount, largest shares first, so the parts always sum to the whole and a claim is never rounded down against the customer | This tool's rule, tested ([`Money.java`](src/main/java/openmsme/amc/domain/Money.java)) |

No tax of any kind is applied. The amounts are your own prices.

## Install and run

Java 21+ and Maven. No runtime dependencies — the JDK's built-in `com.sun.net.httpserver` only; JUnit 5 is test scope.

```sh
mvn -q package
java -jar target/amc-renewal-revenue-engine.jar
# options
java -jar target/amc-renewal-revenue-engine.jar -addr 127.0.0.1:8137 -data ~/amc.json
# tests
mvn -q test
```

Open <http://127.0.0.1:8080/>.

| Flag | Default | Meaning |
| --- | --- | --- |
| `-addr` | `127.0.0.1:8080` | Address to listen on (loopback only by default). |
| `-data` | `./amc-renewal-revenue-engine-data.json` | The local data file. |

Layout: `src/main/java/openmsme/amc/domain` (pure rules, no I/O) · `src/main/java/openmsme/amc/app` (JSON, file store, HTTP server) · `src/main/resources/web` (UI) · `docs/` (GitHub Pages explainer).

## Personal data: where it lives and who can read it

The data file holds **customer names, phone numbers and site addresses**.

- It is one JSON file at the path given by `-data`, shown in the interface and printed at startup.
- It is written atomically (temporary file in the same folder, renamed into place) with **owner-only permissions, `rw-------`**.
- **Who can read it: the operating-system account that runs the tool, and the superuser on that machine.** Nobody else, unless you copy the file elsewhere or change its permissions. Back it up by copying the file — and treat the copy as the same personal data.
- **No outbound network call of any kind**: no account, no telemetry, no update check, no third-party script or font. The tool never contacts WhatsApp, any SMS gateway, or any customer. The `wa.me` and `sms:` links are printed in the page for you to tap on your own device.
- Exported files are named by **contract id only** (`amc-visits-C1.csv`) — never by customer name or phone number.

## Scale

Built and timed at the top of the catalogue entry's range, **2000 contracts** with mixed cadences (monthly to yearly), terms of 12–24 months and about 7,000 promised visits in a year, roughly half of them with register lines and a tenth carrying a correction. On an M2 Max, after warm-up:

| View | Time |
| --- | --- |
| One month of calendar (552 visits due) | ~2 ms |
| One year of calendar (7,130 visits due) | ~5 ms |
| Whole renewal pipeline (1,905 positions) | ~4 ms |
| Loading the 2000 contracts into memory | ~46 ms |

[`ScaleTest`](src/test/java/openmsme/amc/domain/ScaleTest.java) builds the 2000 contracts on every `mvn test` and fails if the calendar or pipeline takes over two seconds — a guard against an accidental quadratic, not a benchmark. It also re-checks the shortfall arithmetic on all 2000.

One caveat at that size: **every write re-serialises the whole file**, so saving at 2000 contracts costs tens of milliseconds. Fine for a person clicking buttons; this is not a tool to drive from a script.

## Scope and accuracy

- A visit register and a renewal reminder list — **not** an accounting system, not field-service dispatch, and not the contract itself. It does not raise invoices, calculate tax, schedule technicians, track spares or route anybody.
- **It does not send messages.** It writes them and gives you a link; you send them. A nudge is never shown as sent unless you marked it so.
- **It is not tamper-evident.** The register is append-only through this tool's interface, but the file underneath is plain JSON: anyone who can write that file can rewrite it. It is evidence of your record-keeping, not proof against a forger.
- Visit dates are what the operator **asserts**, and are labelled that way everywhere. A visit nobody logged reads as not delivered — the right default, but not the same as a visit that did not happen.
- The 30/15/7-day windows and the 7-day recording grace are defaults, not rules. Set them to your firm's practice.
- One operator on one machine. No multi-user locking beyond the single process, no sync between devices, no customer-portal integration.
- Both supported currencies (INR, PHP) have two decimal places; the tool assumes that.
- It knows only what you typed in.

MIT licensed.
