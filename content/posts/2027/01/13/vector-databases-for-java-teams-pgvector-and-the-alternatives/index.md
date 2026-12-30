---
title: "Vector Databases for Java Teams: pgvector and the Alternatives"
date: "2027-01-13"
description: "100,000 vectors in pgvector and Lucene, compared on recall, speed, size and filtering, plus a JDBC prepared statement that made one query take 2.5 seconds."
authors:
  - "abhinav-taduka"
image: "header.jpg"
categories:
  - "AI"
  - "Databases"
  - "Performance"
related_posts:
  - "jvector-1-0"
  - "boosting-similarity-search-with-real-time-stream-processing"
  - "adding-rag-to-jakarta-ee-11-app"
  - "you-dont-need-python-for-ai-in-java"
  - "spring-ai-how-to-write-genai-applications-with-java"
canonical: "https://medium.com/@abhinav.neo/vector-databases-for-java-teams-pgvector-and-the-alternatives-bcf773593604"
---

{{< note >}}
This is part 12 of my [Java to AI series](https://medium.com/@abhinav.neo/list/java-to-ai-70943ef97ee9). IncidentPilot, the running example, is an AI incident copilot built in Java. "Article 5", "Article 7" and so on are earlier parts of the series.
{{< /note >}}

Where should IncidentPilot keep its embeddings? I loaded the same 100,000 vectors into PostgreSQL with pgvector and into Lucene, and measured accuracy, speed, size and filtering. The worst slowdown I found had nothing to do with vectors. It was a JDBC prepared statement.

In Article 11, IncidentPilot learned to find the right runbook by embedding: every runbook section became a list of 768 numbers, and a search compared the question with all of them. That's a full table scan, and for 100 sections it's the right design.

It won't stay 100. Runbooks grow, postmortems and past incidents get indexed next, and at 100,000 vectors that scan took 124 ms per query on my machine. So IncidentPilot needs an index, and an architect has to decide where it lives: in the database the team already runs, in a library inside the JVM, or in a new kind of database.

This article builds all three options behind one Java interface, loads the same vectors into each, and measures them side by side.

## The Java you already know

- **An index trades write work for read speed.** A B-tree costs time on every insert and saves it on every lookup.
- **The planner decides whether to use it.** PostgreSQL may ignore your index because a sequential scan looks cheaper, and `EXPLAIN` is how you find out.
- **Prepared statements get cached plans.** After a statement has run a few times, the database may reuse one plan for every parameter value instead of planning each call.
- **Every new datastore is a system to run.** Backups, upgrades, monitoring, access control, a runbook of its own. That cost doesn't show up in a benchmark.
- **Lucene is already in your stack.** If you run Elasticsearch, OpenSearch or Solr, you run Lucene.

## The AI equivalent: approximate nearest-neighbour indexes

A vector search asks for the *k* stored vectors closest to the query vector. Answering exactly means comparing with every row. A vector index answers **approximately**: it looks at a small part of the data and usually finds the true nearest neighbours, but not always. **Recall** measures how often: if the exact top 10 and the index's top 10 share nine rows, recall is 0.9.

Two index types matter here:

- **HNSW** (Hierarchical Navigable Small World) is a graph. Each vector is linked to some of its neighbours (m links per node), and a search walks the graph towards the query, keeping a list of the best candidates. The list's length (`ef_search` in pgvector) is the knob: longer means more accurate and slower. pgvector, Lucene, Elasticsearch, OpenSearch and Qdrant all offer it.
- **IVFFlat** groups vectors around a set of centre points (lists) and searches only the groups nearest the query (probes). It builds fast, but it searches less accurately for the same speed.

### Where the analogy breaks

A B-tree never changes your query's answer. An approximate index does. The [pgvector README](https://github.com/pgvector/pgvector) says it plainly: unlike typical indexes, you will see different results for queries after adding one. So every number below is two numbers: how fast, and how close to the right answer.

## The build

### 1. One interface, three stores

```java
public interface VectorStore extends AutoCloseable {
    String name();
    void add(List<StoredVector> rows);
    default void finishLoading() { }      // build the index after the bulk load
    List<Neighbor> nearest(float[] query, int k, String service);
}
```

A stored row is an id, a list of services, and the vector. The service argument is a filter, because an on-call engineer rarely wants "the nearest runbook in the company". They want the nearest one for the service that is paging.

The three implementations are an `ExactStore` (Article 11's full scan, kept as the answer key), a `PgVectorStore` and a `LuceneHnswStore`.

### 2. pgvector: a table, an index, a WHERE clause

pgvector is a PostgreSQL extension. Vectors live in an ordinary column next to their metadata:

```sql
CREATE TABLE runbook_sections (
    id        text PRIMARY KEY,
    services  text[] NOT NULL,
    embedding vector(768) NOT NULL);

CREATE INDEX ON runbook_sections USING gin (services);
CREATE INDEX ON runbook_sections USING hnsw (embedding vector_cosine_ops)
    WITH (m = 16, ef_construction = 64);

SELECT id, embedding <=> ? AS distance
FROM runbook_sections
WHERE services @> ARRAY[?]
ORDER BY embedding <=> ?
LIMIT 10;
```

`<=>` is cosine distance, and GIN is PostgreSQL's index type for array values like services. Rows are loaded with `COPY`, PostgreSQL's bulk-load command, and the HNSW index is built afterwards, as you would for any bulk load.

Article 11's rule carries over too. The vectors are only valid for the embedding model and prefixes that made them, so the store records that in a `vector_spaces` table and refuses to open a table under a different model:

```
refused: table bench_hnsw holds vectors from synthetic-clusters (768 dimensions)
but the embedder is another-model (768 dimensions); re-embed into a new table
instead of mixing them
```

### 3. Lucene: the same algorithm as a library

Lucene has had HNSW vector search for years, and Elasticsearch and OpenSearch are built on it. Used directly, it is a dependency in your `pom.xml` and an index directory on disk:

```java
doc.add(new StringField("id", row.id(), Field.Store.YES));
for (String service : row.services()) {
    doc.add(new StringField("service", service, Field.Store.NO));
}
doc.add(new KnnFloatVectorField("vector", row.vector(), DOT_PRODUCT));
writer.addDocument(doc);

// search, with or without a filter
Query filter = service == null ? null : new TermQuery(new Term("service", service));
searcher.search(new KnnFloatVectorQuery("vector", query, 40, filter), 40);
```

`DOT_PRODUCT` only works as cosine similarity if every vector has length 1, so Lucene requires that for both the indexed vectors and the query. IncidentPilot normalizes embeddings before they reach any store. If yours aren't normalized, call Lucene's `VectorUtil.l2normalize` on both sides first.

### 4. The test data

The real runbooks are 100 sections, too few to need an index. For scale I generated 100,000 vectors of 768 dimensions, grouped in clusters the way real embeddings are (many incidents about the same few problems) rather than spread evenly. Each row gets one of 50 services, with a few services owning most rows and a long tail owning very few. A real corpus is what you should measure on; this is what fits on a laptop.

Everything ran on one machine with 2 CPU cores: PostgreSQL 16 with pgvector 0.8.7, Lucene 10.6 with Java's vector API enabled, and Java 21. pgvector's times include a JDBC round trip that Lucene, running in the same JVM, doesn't pay. In the tables, p50 is the median time per query and p95 the time that 95% of queries beat.

### 5. Without a filter

| Store | recall@10 | p50 ms | p95 ms |
| --- | ---: | ---: | ---: |
| exact scan (Java) | 1.000 | 123.7 | 126.7 |
| pgvector HNSW, ef_search=40 (default) | 0.985 | 1.7 | 2.9 |
| pgvector HNSW, ef_search=100 | 1.000 | 2.3 | 4.1 |
| pgvector HNSW, ef_search=200 | 1.000 | 4.7 | 5.6 |
| pgvector IVFFlat lists=100, probes=1 | 0.900 | 1.8 | 2.2 |
| pgvector IVFFlat lists=100, probes=10 | 0.971 | 10.0 | 11.2 |
| pgvector IVFFlat lists=100, probes=25 | 0.986 | 23.9 | 25.8 |
| Lucene HNSW, 40 candidates | 0.998 | 0.6 | 1.4 |
| Lucene HNSW, 100 candidates | 1.000 | 0.9 | 1.1 |

Both HNSW indexes turn a 124 ms scan into one or two milliseconds and stay within a rounding error of the exact answer. On this data, pgvector's default `ef_search` of 40 missed about one neighbour in 70, and 100 missed none. IVFFlat needed six to fourteen times as long to get close to HNSW's accuracy, so HNSW is the default choice unless index build time is the constraint.

### 6. With a filter

Here the two designs part ways. pgvector applies a WHERE clause to what the HNSW index returns. The index hands back about `ef_search` candidates, and the filter throws away the ones for other services. The [pgvector documentation's own example](https://github.com/pgvector/pgvector#filtering): if a condition matches 10% of rows, with the default `ef_search` of 40, only about 4 rows match on average.

With 21.9% of rows matching, I got exactly that:

| WHERE service = 'svc-00' (21.9% of rows) | returned/10 | recall | p50 ms |
| --- | ---: | ---: | ---: |
| exact scan (Java) | 10.0 | 1.000 | 29.5 |
| pgvector HNSW, iterative scan off | 8.2 | 0.810 | 1.6 |
| pgvector HNSW, iterative scan relaxed_order | 10.0 | 0.987 | 1.8 |
| pgvector HNSW, iterative scan strict_order | 10.0 | 0.985 | 1.9 |
| Lucene HNSW | 10.0 | 1.000 | 1.6 |

Without iterative scans, pgvector returned 8.2 rows on average when 10 were asked for, with no error and no warning. [Iterative index scans](https://www.postgresql.org/about/news/pgvector-0.8.0-released-2952/), added in pgvector 0.8.0, fix this. When the filter leaves too few rows, pgvector keeps walking the index instead of stopping. It's off by default, and one setting turns it on:

```sql
SET hnsw.iterative_scan = relaxed_order;
```

There's a trade-off. With `relaxed_order`, rows can come back slightly out of distance order, even though the query says `ORDER BY`, so don't assume the first row is the nearest. `PgVectorStore` re-sorts the rows in Java. To do it in SQL, the [pgvector documentation](https://github.com/pgvector/pgvector#iterative-index-scans) wraps the search in a materialized CTE and sorts again outside it:

```sql
WITH nearest AS MATERIALIZED (
    SELECT id, embedding <=> ? AS distance
    FROM runbook_sections
    WHERE services @> ARRAY[?]
    ORDER BY distance
    LIMIT 10
)
SELECT id, distance FROM nearest
ORDER BY distance + 0;   -- the + 0 is needed on PostgreSQL 17 and later
```

`strict_order` keeps the order exact. In this test it cost 0.1 ms more, with almost the same recall.

Lucene works the other way round. It finds the matching documents first, then walks the graph accepting only those. If too few match, or the search visits too many vectors, it switches to an exact comparison, as described in the [KnnFloatVectorQuery documentation](https://lucene.apache.org/core/10_2_1/core/org/apache/lucene/search/KnnFloatVectorQuery.html). It returned all 10 rows with perfect recall without any tuning.

For rarer services, PostgreSQL's planner made a good call I hadn't asked for:

| service | share of rows | pgvector plan | recall | p50 ms |
| --- | ---: | --- | ---: | ---: |
| svc-09 | 2.2% | GIN index, then sort by distance | 1.000 | 15.0 |
| svc-49 | 0.4% | GIN index, then sort by distance | 1.000 | 3.0 |
| svc-09 / svc-49 in Lucene |  |  | 1.000 | 1.7 / 0.5 |

It used the ordinary GIN index on services, scored the matching rows exactly, and skipped HNSW entirely. That's exact and fast enough. The costs differ from Lucene's mainly because a 768-dimension vector is about 3 KB, which PostgreSQL stores out of line, so each row scored means another read.

### 7. The 2.5-second query

My first version of the filtered query ran in 3 ms in psql and 2,463 ms from Java. Same SQL, same database, same parameters.

The cause is two decisions that are each reasonable on their own:

- **I bound the vector as a string** and cast it in SQL: `embedding <=> ?::vector`, with `setString`. It's the obvious first attempt.
- **pgjdbc server-prepares a statement after five executions** (its `prepareThreshold`). From then on, PostgreSQL may switch to a *generic plan*, one plan reused for every parameter value.

A generic plan can't see which service is being filtered on, so it guessed 0.5% of rows and chose "find every matching row with the GIN index, then sort them by distance". For a service with 21,927 rows, that sort scores every one of them. And because the vector was a string, the `::vector` cast wasn't folded into a constant: it parsed 768 numbers again for every row it scored.

| `WHERE service = 'svc-00'` | recall | p50 ms |
| --- | ---: | ---: |
| vector bound as text, PostgreSQL default plan caching | 1.000 | 2462.9 |
| vector bound as vector, default plan caching | 1.000 | 113.1 |
| vector bound as vector, custom plans, iterative scan | 0.987 | 1.8 |

Two changes fixed it. Bind the vector as pgvector's own type, so there's nothing to cast:

```java
PGobject typed = new PGobject();
typed.setType("vector");
typed.setValue(Vectors.toPgVector(query));   // "[0.012,-0.034,...]"
ps.setObject(1, typed);
```

Then plan filtered vector queries with their real values, so the planner can choose HNSW for a common service and the GIN index for a rare one. The store sets `SET LOCAL plan_cache_mode = force_custom_plan` in the query's transaction. Adding `prepareThreshold=0` to the JDBC URL, which stops pgjdbc from server-preparing statements, has a similar effect for a whole application.

This is the most Java-specific finding in the article, and no vector database benchmark would have shown it. The query was fast and correct in every tool except the application.

### 8. Size, build time and limits

| Store | Load | Index build | On disk |
| --- | ---: | ---: | ---: |
| pgvector HNSW | 16.3 s | 39.1 s | 424 MB table + 410 MB index |
| pgvector IVFFlat | 16.6 s | 3.2 s | 424 MB table + 410 MB index |
| Lucene HNSW | 114.1 s | 1.1 s | 315 MB |
| raw float32 vectors |  |  | 307 MB |

pgvector keeps each vector twice: once in the table and once in the index. A fast HNSW search wants both in memory, so plan about 830 MB of RAM for these 100,000 vectors, not 307 MB.

Lucene's load is slow because it builds the graph as documents arrive, on one indexing thread. pgvector builds the whole graph in one `CREATE INDEX` after the load, which can use parallel workers.

Dimensions have a ceiling. The HNSW index refused a 3,072-dimension column, the size of some hosted embedding models:

```
ERROR: column cannot have more than 2000 dimensions for hnsw index
```

The [pgvector README](https://github.com/pgvector/pgvector) lists the limits: 2,000 dimensions for vector and 4,000 for `halfvec`, its half-precision type. The same index on `halfvec(3072)` was created without complaint, and it halves the memory too.

### 9. The real runbooks

Finally, the 31 labelled questions from Article 11 (hit@1, hit@3 and MRR are defined there), asked of the real runbook sections, embedded once with `nomic-embed-text` and stored three ways:

| Store | hit@1 | hit@3 | MRR | Compared with the exact scan |
| --- | ---: | ---: | ---: | --- |
| exact scan | 26/31 | 31/31 | 0.91 |  |
| pgvector HNSW | 26/31 | 31/31 | 0.91 | same rank as exact on 31/31 |
| Lucene HNSW | 26/31 | 31/31 | 0.91 | same rank as exact on 31/31 |

Identical answers, as they should be. And at 100 rows PostgreSQL didn't use the HNSW index at all: the plan was a sequential scan and a sort, which is the right plan for a table that small.

The runbooks also showed a modelling problem no benchmark shows. 18 of the 20 runbooks apply to "any JVM service" or "any service using Kafka", not to a named service. Filter by `service = 'payment-service'` and almost every runbook disappears. A filter is only as good as the metadata behind it, and "applies to everything" needs its own representation before you filter on it.

## The alternatives

I measured two options. The market has many more, and [Spring AI's VectorStore abstraction](https://docs.spring.io/spring-ai/reference/api/vectordbs.html) alone supports around twenty, from Azure Vector Search, Cassandra, Chroma and Elasticsearch to Milvus, MongoDB Atlas, Neo4j, OpenSearch, Oracle, Pinecone, Qdrant, Redis and Weaviate. Here is how I'd sort them for a Java team:

- **The database you already run.** PostgreSQL has pgvector. Oracle, MongoDB Atlas, Redis, Cassandra and MariaDB all have vector search now and appear in that list. The vectors sit next to the rows they describe, in the same transactions, backups and access controls.
- **The search cluster you already run.** Elasticsearch and OpenSearch give you Lucene's HNSW plus the BM25 keyword search that won so many queries in Article 11, which makes a hybrid nearly free. One difference from my numbers: [Elasticsearch quantizes float vectors by default](https://www.elastic.co/docs/solutions/search/vector/knn/approximate-knn), storing them compressed. That cuts memory, and it's worth measuring recall on your data.
- **Lucene inside the application.** No server at all, and the fastest numbers here. That suits a read-mostly index that ships with a service, but you own replication, backups and updates yourself.
- **A dedicated vector database.** Qdrant, Milvus, Weaviate, Pinecone. Their selling point is the part pgvector made me tune. [Qdrant, for example, filters during the graph search](https://qdrant.tech/documentation/search-design/vector-search-filtering/): it scores the matching points directly when few match, and otherwise walks the graph skipping the rest. That earns its keep when filtered search over very large collections is the main workload. The price is one more stateful system to run, secure and keep in sync with the data it describes.

## What IncidentPilot will use

pgvector, configured from what this article measured:

- HNSW with `ef_search = 100`: perfect recall here at 2.3 ms.
- `hnsw.iterative_scan = relaxed_order`, with the rows re-sorted by distance, so a service filter returns short far less often. A very selective filter can still hit `hnsw.max_scan_tuples` (20,000 by default) or the memory limit, so code that needs a full page should check the row count and have a fallback, such as an exact search.
- Vectors bound as the vector type, and custom plans for filtered queries.
- The embedding space recorded in the database and checked on startup.

The deciding reason isn't speed; Lucene was faster. Runbooks, postmortems and incident history will live in PostgreSQL anyway, and a runbook edit should update its text and its vector in one transaction. Spring AI's [PgVectorStore](https://docs.spring.io/spring-ai/reference/api/vectordbs/pgvector.html) is the next article's starting point, and now I know what to check it for.

## Production gotchas

- **Measure recall, not just latency.** An approximate index can be fast and wrong. Keep an exact scan, or a labelled question set, to compare against.
- **Filtered HNSW queries return short by default.** Turn on iterative scans (pgvector 0.8 or later), or use partial indexes or partitions for big tenants. Check the row count either way, because an iterative scan can stop early too.
- **Read the plan.** PostgreSQL may skip the vector index for a selective filter or a small table. That's often right, but `EXPLAIN` is the only way to know.
- **Check plans from the driver, not from psql.** Prepared statements and generic plans made this query more than a thousand times slower. Bind vectors as their own type.
- **Memory is about twice the raw vectors.** Table plus index, here 830 MB for 307 MB of floats. `halfvec` halves it.
- **Check the version you're actually getting.** My distribution's package was pgvector 0.6.0, without iterative scans. The changelog for later 0.8 releases includes fixes for possible HNSW index corruption during vacuum and a buffer overflow in parallel HNSW builds.
- **A new embedding model means a new table.** Vectors from two models can't be mixed, so plan re-embedding as a migration, not an update.

## What I got wrong

**I wrote the 2.5-second query.** The text binding and the `::vector` cast were my first version, and I only found the problem because the Java numbers disagreed with psql by a factor of several hundred.

**I almost benchmarked an old pgvector.** The operating system's package installed 0.6.0, which has no iterative scans. I built 0.8.1 from source, started measuring, then found that 0.8.7 was current, and reran everything.

**My first Lucene numbers were unfair.** Lucene printed a warning that Java's vector API wasn't enabled, so it was comparing vectors with plain loops while pgvector was compiled for this CPU. I added `--add-modules jdk.incubator.vector` and reran.

**My first full run measured the disk.** `ef_search=40` came out slower than 100, which can't be right for the same index. The table and index didn't fit in PostgreSQL's buffer cache. The benchmark now prewarms both, and the Docker Compose file gives PostgreSQL enough memory.

## Your turn

Where do your team's embeddings live, or where will they? If you've run filtered vector search in production, did it return short before you noticed? Tell me in the comments.

The code is in the [incident-pilot](https://github.com/JavaToAILab/incident-pilot) repo (tag `article-12`): the three stores, the benchmark, and a Docker Compose service for pgvector. Every article is in the [Java to AI](https://medium.com/@abhinav.neo/list/java-to-ai-70943ef97ee9) list.
