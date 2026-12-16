---
title: "Encrypting Hibernate Fields You Can Still Rotate Later, with Bulla"
date: "2027-01-04"
description: "Seal sensitive JPA entity fields with one annotation, bind each value to its row, and rotate keys without re-encrypting your data."
authors:
  - "james-carman"
image: "bulla-hero.jpg"
categories:
  - "Security"
  - "Databases"
  - "Library"
related_posts:
  - "dpop-what-it-is-how-it-works-and-why-bearer-tokens-arent-enough"
  - "tiberius-a-security-testing-framework-for-llm-applications-in-java"
  - "spring-boot-jpa-vs-jdbc"
---

Encrypting a database column is the easy part. Living with it is harder. A year later the key has
to be rotated, the security team wants it in a KMS instead of an environment variable, and someone
asks about post-quantum algorithms. If the encryption was hard-coded to one algorithm and one key,
each of those becomes a migration that decrypts and re-encrypts every row.

[Bulla](https://github.com/jwcarman/bulla) is an open-source (Apache 2.0) envelope encryption
library for Java 25 built around that problem, and since 0.3 it has a Hibernate module: mark a
field `@Sealed` and its column holds only an encrypted envelope, while your code keeps reading and
writing plain strings. This article walks through it with a small Spring Boot service.

{{< note >}}
Bulla is pre-1.0. Its byte format is frozen and pinned by published test vectors, but the Java API
may still change in 0.x releases, and the design has not yet been independently audited.
{{< /note >}}

## Envelopes that describe themselves

Envelope encryption means every value gets its own random data key, and that data key is then
wrapped by a longer-lived key: a local master key, an ML-KEM key pair, or a key held in a KMS or
HSM. Bulla's envelopes record everything needed to open them again: the data cipher, how the data
key was wrapped, the key's id, and the writer's signature if there is one.

That has two consequences that matter for a database:

- **Old and new values live side by side.** A value sealed under last year's key and one sealed
  this morning sit in the same column, and each one says how to open it.
- **Changing keys is a rewrap.** Moving to a new key, a KEM or another KMS rewrites only the small
  key layer of an envelope. The data itself is never re-encrypted to change keys.

What new values use, what old values may still use, and what is refused is configuration, not
code.

## Setup

Add the Spring Boot starter and the Hibernate module, with the BOM keeping their versions aligned:

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>org.jwcarman.bulla</groupId>
      <artifactId>bulla-bom</artifactId>
      <version>0.3.3</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>

<dependencies>
  <dependency>
    <groupId>org.jwcarman.bulla</groupId>
    <artifactId>bulla-spring-boot-starter</artifactId>
  </dependency>
  <dependency>
    <groupId>org.jwcarman.bulla</groupId>
    <artifactId>bulla-hibernate</artifactId>
  </dependency>
</dependencies>
```

Then configure one key:

```yaml
bulla:
  keys:
    main:
      alg: LOCAL-HKDF-SHA256
      kid: main-2026                  # never change it
      secret: ${BULLA_MAIN_SECRET}
```

`LOCAL-HKDF-SHA256` is Bulla's simplest key: a 32-byte secret that you hold yourself, rather than
in a KMS. For each value, Bulla derives a one-time key from that secret with HKDF-SHA256 and a fresh
random salt, and uses it to wrap the value's data key with AES-256-GCM. The secret is 32 random bytes in
base64 (`openssl rand -base64 32`), and it comes from the environment or a secret store, never from
a file you commit.

That's all the wiring there is: the auto-configuration builds a `Bulla` bean from these
properties and installs the Hibernate module in Spring Boot's `EntityManagerFactory`.

## Sealing a field

Here is the entity from the
[example application](https://github.com/jwcarman/bulla/tree/main/examples/hibernate), a patient
service where each clinic is a tenant:

```java
@Entity
public class Patient {

  @Id private UUID id = UUID.randomUUID();

  @TenantId private String clinic;

  private String name;

  @Sealed("patient.ssn")
  @Column(length = 1000)
  private String ssn;
}
```

The application reads and writes `ssn` as an ordinary `String`. The value is sealed as Hibernate
binds it into an `INSERT` or `UPDATE`, and opened again as the row is loaded. What lands in the
`ssn` column is an envelope in text form, a `bulla1.` prefix and a few hundred characters of
base64:

```
bulla1.iUJVTAEAAAAA2QESQUVTLTI1Ni1HQ00tU0hBMjU2AAEAAJ5Q...
```

That's also why the column needs a length. Envelopes are much longer than the values in them, and
the module refuses to start if a sealed column is shorter than 512 characters, rather than letting
the database truncate envelopes later.

## Each value is bound to its row

The string `"patient.ssn"` is the value's *purpose*. Together with the row's id and tenant, it is
bound into the envelope's authentication. The id and tenant aren't stored in the envelope; they
have to match when it is opened. So:

- an SSN copied from one patient's row into another's refuses to open;
- a value copied from clinic `north` into clinic `south` refuses to open;
- a value copied into a different sealed column refuses to open.

Someone with write access to the database can't move sensitive values around and have the
application read them as genuine. A value that won't open fails the load with a
`SealedFieldException` naming the entity, field and row, never the value.

Binding to the id has one requirement: the id must exist before the row is written. That's why the
entity assigns a UUID in Java. A database-generated `IDENTITY` id is refused at startup, as are
several other mappings that would quietly leak or break sealed values, such as a sealed field in a
second-level-cached entity.

## A test that guards the bindings

Because a value opens only under exactly the binding it was sealed with, renaming the `@Id` field
or the purpose would make every existing row unreadable. The module comes with a check for that,
and it's worth making it the first test you write:

```java
@SpringBootTest
class SealedBindingsTest {

  @Test
  void sealed_bindings_are_unchanged(@Autowired BullaHibernate sealed) {
    sealed.assertBindingsUnchanged();
  }
}
```

Its first run writes `src/test/resources/bulla-bindings.txt` and fails, so you commit the file. It
holds one line per purpose:

```text
patient.ssn  id:UUID  tenant
```

From then on, a change that would strand existing data fails the build, and the message says how to
fix it.

## Rotating the key

When the time comes to retire `main-2026`, generate a new secret for a new key, keep the old secret
under a new name, and mark the old key `decrypt-only`:

```yaml
bulla:
  keys:
    main:
      alg: LOCAL-HKDF-SHA256
      kid: main-2027
      secret: ${BULLA_MAIN_SECRET}
    main-2026:
      alg: LOCAL-HKDF-SHA256
      kid: main-2026
      secret: ${BULLA_MAIN_SECRET_2026}
      state: decrypt-only             # opens last year's data, never seals
```

New and updated rows are sealed under `main-2027` straight away. Rows sealed under `main-2026` still
open, and Bulla reports them as stale. Every write of a row reseals it under the current key, and
for rows nobody writes, the module has a refresh sweep:

```java
@Transactional
public RefreshBatch refresh() {
  return sealed.refresh(em, Patient.class, 500);
}

@Transactional
public RefreshBatch refresh(Object after) {
  return sealed.refresh(em, Patient.class, after, 500);
}
```

Each batch runs in its own transaction and starts after the last id the one before it read, so
rows added or deleted while the sweep runs can't make it miss one:

```java
var batch = service.refresh();
while (batch.after().isPresent()) {
  batch = service.refresh(batch.after().get());
}
```

The sweep reads ids and envelopes without loading entities. For a key change it only rewraps each
envelope's small key layer; the data inside isn't re-encrypted. It replaces a value only if its
column still holds the envelope it read, so it never overwrites a concurrent update.

Two kinds of value stay on the old key, and each batch counts them. `blocked()` counts values that
couldn't be resealed yet, because a key service was down or the value must be re-endorsed: fix the
cause and sweep again. `refused()` lists the ids of rows whose value can't be opened at all (moved
from another row, or tampered with), so one bad row doesn't stop the sweep: look into those rows.

Run the sweep for every tenant, each with an entity manager scoped to that tenant: a sweep of
`north` leaves `south` alone. Drop `main-2026` only once a sweep of every clinic reports nothing
blocked or refused, because anything still sealed under it won't open after that.

The same steps move you off the local key altogether: to a post-quantum ML-KEM key pair (on the
JDK alone, since Java 24), or to a key held in AWS KMS, Google Cloud KMS, Azure Key Vault, OpenBao
or an HSM through PKCS#11. Add the new key, make the old one decrypt-only, and sweep.

## Things to know

- **You can't query by a sealed value.** Every row holds a different envelope, so
  `findBySsn("123-45-6789")` can't match anything. The module refuses to bind plaintext to a sealed
  column, so such a query fails loudly instead of quietly returning nothing.
- **Hibernate holds plaintext in memory**, as with any converter. Keep Hibernate's bind logging
  (`org.hibernate.orm.jdbc.bind`) below `TRACE` in production; the module warns at startup if it
  isn't.
- **Envers history stays sealed.** Audit rows are bound like the entity's own, and history read
  back through `AuditReader` opens like any other entity. Keep old keys as decrypt-only for as long
  as you keep history.
- **Adopting it on existing data** means a new sealed column next to the old plaintext one, a
  backfill, and then dropping the old column. There is deliberately no mode that accepts plaintext
  on read, since it would let anyone who can write to the database plant values.

## Try it

The [example application](https://github.com/jwcarman/bulla/tree/main/examples/hibernate) is a
runnable Spring Boot service with Postgres in Docker Compose, Liquibase, Envers history and tests.
Run it, admit a patient, and look at the `patient` and `patient_aud` tables from your IDE: only
envelopes.

- Source: [Bulla on GitHub](https://github.com/jwcarman/bulla)
- Documentation: [the Bulla documentation site](https://jwcarman.github.io/bulla/), including the
  [Hibernate guide](https://jwcarman.github.io/bulla/hibernate/)

Bulla also covers values outside JPA, streaming of large values, ML-KEM key wrapping and ML-DSA
writer signatures on the JDK alone, and a CNSA 2.0 profile. Feedback on the API, and on what you'd need before using it in
production, is very welcome in the project's GitHub issues.
