---
title: "DuckDB's Friendly SQL vs. Standard SQL: Nine Ways DuckDB Wins"
date: "2026-01-01"
description: "Nine DuckDB shortcuts, from FROM-first queries to QUALIFY, next to the standard SQL they replace. Same results, far less typing."
authors:
  - "geertjan-wielenga"
image: "cover.jpg"
categories:
  - "Databases"
  - "DuckDB"
related_posts:
  - "duckdb-2-0-is-here"
  - "embedding-duckdb-in-a-maven-app-and-using-it-for-things-that-arent-databases"
  - "duckdb-in-spring-batch-replace-in-memory-java-loops-with-one-sql-statement"
  - "jooq-with-duckdb"
---

Anyone who writes analytical SQL knows the routine. You type out every column name in `GROUP BY`, wrap window functions in subqueries just to filter on them, and copy the same `CASE WHEN` once per pivot column. Asking for the top rep in each city, with net sales split by month, looks like this:

```sql
SELECT city, rep, jan, feb  -- ...and the other ten months
FROM (
    SELECT city, rep,
           SUM(CASE WHEN EXTRACT(MONTH FROM sold_on) = 1 THEN sales_net ELSE 0 END) AS jan,
           SUM(CASE WHEN EXTRACT(MONTH FROM sold_on) = 2 THEN sales_net ELSE 0 END) AS feb,
           -- ...and ten more lines like these for the rest of the year
           ROW_NUMBER() OVER (PARTITION BY city ORDER BY SUM(sales_net) DESC) AS rn
    FROM sales
    GROUP BY city, rep  -- every non-aggregated column, typed out again
) ranked                -- a subquery only so that rn can be filtered
WHERE rn = 1
ORDER BY city, rep;
```

DuckDB, the in-process analytical database, does away with most of that through what it calls [*friendly SQL*](https://duckdb.org/docs/2.0/sql/dialect/friendly_sql.html).

This article puts nine of those features next to the standard SQL (ISO SQL:2016) you would have to write without them. Every pair was run against DuckDB 2.0.1, and both versions return the same rows. The difference is how much you have to write to get there.

## The test data

All examples use two small tables, designed so each feature has something to show:

```sql
CREATE OR REPLACE TABLE sales AS
FROM (VALUES
    ('Dublin', 'Ann',  DATE '2026-01-05', 120.0, 80.0,  ['web', 'promo',]),
    ('Dublin', 'Ben',  DATE '2026-01-09', 200.0, 150.0, ['store']),
    ('Cork',   'Cara', DATE '2026-02-11', 90.0,  60.0,  ['web']),
    ('Cork',   'Dan',  DATE '2026-02-20', 310.0, 210.0, ['store', 'vip']),
) t(city, rep, sold_on, sales_gross, sales_net, tags);

CREATE OR REPLACE TABLE sales_2025 AS
SELECT 'Galway' AS city, 75.0 AS sales_net, 'Eve' AS rep;  -- different column order, fewer columns
```

This setup already uses five DuckDB features, and each one removes a small, everyday annoyance:

- **[`CREATE OR REPLACE`](https://duckdb.org/docs/2.0/sql/statements/create_table.html#create-or-replace)** drops and recreates the table in one statement. A setup script can be re-run as often as you like, with no `DROP TABLE` boilerplate in front of every table and no "table already exists" error halfway through.
- **No `SELECT`.** With [FROM-first syntax](https://duckdb.org/docs/2.0/sql/query_syntax/from.html#from-first-syntax), `AS FROM (...)` means `AS SELECT * FROM (...)`. You write the part that carries information, where the data comes from, and skip the `SELECT *` you would have typed anyway.
- **[Trailing commas](https://duckdb.org/docs/2.0/sql/dialect/friendly_sql.html#trailing-commas).** The `VALUES` list and the list literal `['web', 'promo',]` both end in a comma. Every row looks the same, so you can add, delete, reorder or comment out the last row without fixing the line above it. In version control, adding a row changes one line instead of two, so diffs show only what really changed.
- **A real list column.** `tags` is a [`VARCHAR[]` list](https://duckdb.org/docs/2.0/sql/data_types/list.html#creating-lists), so a sale's tags stay in the row they belong to. There's no separate tags table to create and join, and no comma-separated string to split apart later. DuckDB's list functions query the values directly.
- **Type inference.** There are no column types to declare. `DATE '2026-01-05'` makes `sold_on` a `DATE`, the list literals make `tags` a `VARCHAR[]`, and the numbers become exact decimals, all worked out from the data you wrote.

Here's the same setup in standard SQL:

```sql
DROP TABLE IF EXISTS sales;
CREATE TABLE sales (
    city        VARCHAR(20),
    rep         VARCHAR(20),
    sold_on     DATE,
    sales_gross DECIMAL(12, 2),
    sales_net   DECIMAL(12, 2),
    tags        VARCHAR(20) ARRAY
);
INSERT INTO sales VALUES
    ('Dublin', 'Ann',  DATE '2026-01-05', 120.0, 80.0,  ARRAY['web', 'promo']),
    ('Dublin', 'Ben',  DATE '2026-01-09', 200.0, 150.0, ARRAY['store']),
    ('Cork',   'Cara', DATE '2026-02-11', 90.0,  60.0,  ARRAY['web']),
    ('Cork',   'Dan',  DATE '2026-02-20', 310.0, 210.0, ARRAY['store', 'vip']);

DROP TABLE IF EXISTS sales_2025;
CREATE TABLE sales_2025 (
    city      VARCHAR(20),
    sales_net DECIMAL(12, 2),
    rep       VARCHAR(20)
);
INSERT INTO sales_2025 VALUES ('Galway', 75.0, 'Eve');
```

Three statements per table instead of one, and a type to declare for every column. Even this is generous to the standard: `DROP TABLE IF EXISTS` isn't in the ISO text, and the array type is missing entirely from MySQL and SQL Server.

## 1. FROM-first and percentage limits

```sql
-- DuckDB
FROM sales ORDER BY sold_on LIMIT 50%;
```

A query that [starts with `FROM`](https://duckdb.org/docs/2.0/sql/query_syntax/from.html#from-first-syntax) means `SELECT *`. When you're exploring data, "show me this table" is the question you ask most, and now it's two words. Starting with `FROM` also matches how you think about a query: first where the data comes from, then what to do with it.

[`LIMIT` takes a percentage](https://duckdb.org/docs/2.0/sql/query_syntax/limit.html), so you get a fixed share of the table, half here, without counting the rows first. That makes it easy to look at a quick sample of a table of any size. The standard has had percentage limits since SQL:2008 (`FETCH FIRST 50 PERCENT ROWS ONLY`), but most engines never implemented them, PostgreSQL and MySQL included. So the portable version means window functions:

```sql
-- Standard
SELECT city, rep, sold_on, sales_gross, sales_net, tags
FROM (
    SELECT s.*,
           ROW_NUMBER() OVER (ORDER BY sold_on) AS rn,
           COUNT(*)     OVER ()                 AS total
    FROM sales s
) x
WHERE rn <= total * 0.5
ORDER BY sold_on;
```

Both return Ann and Ben. One line against nine.

## 2. EXCLUDE and REPLACE

```sql
-- DuckDB
SELECT * EXCLUDE (tags) REPLACE (upper(city) AS city) FROM sales;

-- Standard
SELECT UPPER(city) AS city, rep, sold_on, sales_gross, sales_net FROM sales;
```

With six columns, the difference is small. With sixty, [`EXCLUDE`](https://duckdb.org/docs/2.0/sql/expressions/star.html#exclude-clause) is the difference between a readable query and a wall of names. You say exactly what you mean: everything except `tags`, with `city` in upper case. [`REPLACE`](https://duckdb.org/docs/2.0/sql/expressions/star.html#replace-clause) changes a column in its original position under its original name, so the shape of the result stays the same and only the values change.

## 3. Reusable aliases, prefix aliases and function chaining

```sql
-- DuckDB
SELECT
    rep_code:   rep.upper().left(2),
    margin:     sales_gross - sales_net,
    margin_pct: round(margin / sales_gross * 100, 1),
FROM sales
WHERE margin_pct > 25
ORDER BY ALL;
```

This one query uses four features, each with its own payoff:

- **[Prefix aliases](https://duckdb.org/docs/2.0/sql/query_syntax/select.html)** (`name: expr`) put the column name first, so the left edge of the `SELECT` list reads like a list of the result's columns, the way variables line up in code.
- **[Function chaining](https://duckdb.org/docs/2.0/sql/functions/overview.html#function-chaining-via-the-dot-operator)** (`rep.upper().left(2)`) reads left to right, in the order the steps happen. The nested form, `UPPER(SUBSTRING(...))`, has to be read from the inside out.
- **[Reusable aliases](https://duckdb.org/docs/2.0/sql/dialect/friendly_sql.html)** let `margin_pct` build on `margin` instead of repeating `sales_gross - sales_net`. You write each calculation once, so it can't drift out of step with its copies.
- **Aliases in `WHERE`** let you filter on `margin_pct` by name instead of pasting the whole formula into the condition.

In standard SQL, an alias isn't visible in the same `SELECT` list or in `WHERE`, so each step needs its own CTE:

```sql
-- Standard
WITH base AS (
    SELECT UPPER(SUBSTRING(rep FROM 1 FOR 2)) AS rep_code,
           sales_gross - sales_net            AS margin,
           sales_gross
    FROM sales
),
pct AS (
    SELECT rep_code, margin,
           ROUND(margin / sales_gross * 100, 1) AS margin_pct
    FROM base
)
SELECT rep_code, margin, margin_pct
FROM pct
WHERE margin_pct > 25
ORDER BY rep_code, margin, margin_pct;
```

Both return Ann, Cara and Dan. Ben's margin is exactly 25%, so the strict `>` drops him. Even the function names get longer: `LEFT()` isn't standard, so it becomes `SUBSTRING ... FROM ... FOR`.

## 4. COLUMNS(), GROUP BY ALL and FILTER

```sql
-- DuckDB
SELECT
    city,
    sum(COLUMNS('sales_.*')),
    count(*) FILTER (WHERE sales_net > 100) AS big_deals,
FROM sales
GROUP BY ALL
ORDER BY ALL DESC;
```

[`COLUMNS('sales_.*')`](https://duckdb.org/docs/2.0/sql/expressions/star.html#columns-expression) applies `sum` to every column matching the regex, and [`GROUP BY ALL`](https://duckdb.org/docs/2.0/sql/query_syntax/groupby.html#group-by-all) groups by every non-aggregated column in the `SELECT` list. Add a `sales_tax` column tomorrow and this query picks it up with no edits. `GROUP BY ALL` also removes a classic error: forgetting to repeat a column in `GROUP BY` after adding it to `SELECT`. [`ORDER BY ALL`](https://duckdb.org/docs/2.0/sql/query_syntax/orderby.html#order-by-all) sorts by every column from left to right, which gives a stable, predictable order without listing anything.

```sql
-- Standard
SELECT city,
       SUM(sales_gross) AS sales_gross,
       SUM(sales_net)   AS sales_net,
       COUNT(*) FILTER (WHERE sales_net > 100) AS big_deals
FROM sales
GROUP BY city
ORDER BY city DESC, sales_gross DESC, sales_net DESC, big_deals DESC;
```

[`FILTER (WHERE ...)`](https://duckdb.org/docs/2.0/sql/query_syntax/filter.html) appears in both: it has been standard since SQL:2003, and DuckDB supports it in full. Many engines still don't, MySQL and SQL Server among them, where you're back to `SUM(CASE WHEN sales_net > 100 THEN 1 ELSE 0 END)`.

## 5. UNION BY NAME

`sales_2025` lists its columns in a different order (`city, sales_net, rep`) and is missing three of them. A plain `UNION ALL` matches by position and needs the same number of columns on both sides, so here it simply fails. DuckDB matches by name and fills the gaps with `NULL`:

```sql
-- DuckDB
FROM sales UNION ALL BY NAME FROM sales_2025;
```

In standard SQL, you line up the columns yourself and write each missing one as a typed `NULL`:

```sql
-- Standard
SELECT city, rep, sold_on, sales_gross, sales_net, tags FROM sales
UNION ALL
SELECT city, rep,
       CAST(NULL AS DATE),
       CAST(NULL AS DECIMAL(12, 2)),
       sales_net,
       CAST(NULL AS VARCHAR(20) ARRAY)
FROM sales_2025;
```

The standard defines `UNION CORRESPONDING`, which matches by name, but almost no engine implements it. When you combine exports from systems whose schemas drift over time, [`BY NAME`](https://duckdb.org/docs/2.0/sql/query_syntax/setops.html#union-all-by-name) turns a fiddly, error-prone job into one line.

## 6. List comprehensions, lambdas and slicing

```sql
-- DuckDB
SELECT
    rep,
    loud_tags: [t.upper() FOR t IN tags IF t != 'promo'],
    tag_sizes: list_transform(tags, lambda t: len(t)),
    first_tag: tags[1],
    initials:  rep[:1],
FROM sales;
```

If you know Python, you can read this right away:

- **The [list comprehension](https://duckdb.org/docs/2.0/sql/functions/list.html)** transforms and filters a list in one expression, inside the row it belongs to. No unnesting, no regrouping.
- **The [lambda](https://duckdb.org/docs/2.0/sql/functions/lambda.html)** passes a small function to `list_transform`, so any expression can run on every element.
- **[Indexing](https://duckdb.org/docs/2.0/sql/functions/list.html#listindex)** with `tags[1]` reads an element directly.
- **[Slicing](https://duckdb.org/2022/05/04/friendlier-sql.html#string-slicing)** with `rep[:1]` takes part of a string with the same syntax as for lists, so you only have one notation to remember.

Standard SQL has arrays but no comprehensions or lambdas. You turn the array into rows, work on the rows, and build the array again:

```sql
-- Standard
SELECT s.rep,
       ARRAY(SELECT UPPER(u.tag)
             FROM UNNEST(s.tags) WITH ORDINALITY AS u(tag, n)
             WHERE u.tag <> 'promo'
             ORDER BY u.n)                 AS loud_tags,
       ARRAY(SELECT CHAR_LENGTH(u.tag)
             FROM UNNEST(s.tags) WITH ORDINALITY AS u(tag, n)
             ORDER BY u.n)                 AS tag_sizes,
       s.tags[1]                           AS first_tag,
       SUBSTRING(s.rep FROM 1 FOR 1)       AS initials
FROM sales s;
```

`WITH ORDINALITY` is needed just to keep the elements in their original order. This is the biggest gap in readability in the whole comparison.

## 7. PIVOT

```sql
-- DuckDB
PIVOT (SELECT *, month_no: month(sold_on) FROM sales)
ON city USING sum(sales_net) GROUP BY month_no ORDER BY month_no;
```

DuckDB works out the output columns from the data, so you get one column per city without naming any of them. Standard SQL has no [`PIVOT`](https://duckdb.org/docs/2.0/sql/statements/pivot.html). You write one filtered aggregate per output column:

```sql
-- Standard
SELECT EXTRACT(MONTH FROM sold_on)                   AS month_no,
       SUM(sales_net) FILTER (WHERE city = 'Cork')   AS "Cork",
       SUM(sales_net) FILTER (WHERE city = 'Dublin') AS "Dublin"
FROM sales
GROUP BY EXTRACT(MONTH FROM sold_on)
ORDER BY month_no;
```

The cost is more than typing. **You have to know the cities in advance**, and every new city in the data means editing the query. DuckDB's version keeps working as the data grows.

## 8. QUALIFY

```sql
-- DuckDB
SELECT city, rep, sales_net
FROM sales
QUALIFY row_number() OVER (PARTITION BY city ORDER BY sales_net DESC) = 1;

-- Standard
SELECT city, rep, sales_net
FROM (
    SELECT city, rep, sales_net,
           ROW_NUMBER() OVER (PARTITION BY city ORDER BY sales_net DESC) AS rn
    FROM sales
) ranked
WHERE rn = 1;
```

Window functions can't appear in `WHERE`, so the standard version needs a subquery and a throwaway column. "Top N per group" is one of the most common analytical questions, and [`QUALIFY`](https://duckdb.org/docs/2.0/sql/query_syntax/qualify.html) answers it in one clause. Snowflake, BigQuery, Databricks and Teradata support it too, but it's still missing from the ISO text and from PostgreSQL.

## 9. SUMMARIZE and DESCRIBE

[`SUMMARIZE sales`](https://duckdb.org/docs/2.0/guides/meta/summarize.html) profiles every column at once, with minimum, maximum, approximate distinct count, null percentage, quartiles and more. Standard SQL has no equivalent, so you write the aggregates yourself, one block per column:

```sql
-- Standard (shown for one column)
SELECT 'sales_net'                          AS column_name,
       CAST(MIN(sales_net) AS VARCHAR(30)) AS min_value,
       CAST(MAX(sales_net) AS VARCHAR(30)) AS max_value,
       COUNT(DISTINCT sales_net)           AS distinct_values
FROM sales;
```

That covers three statistics for one column. `SUMMARIZE` gives you all of them, for every column, in two words. For the schema, [`DESCRIBE sales`](https://duckdb.org/docs/2.0/guides/meta/describe.html) replaces a query against `information_schema.columns`:

```sql
SELECT column_name, data_type
FROM information_schema.columns
WHERE table_name = 'sales'
ORDER BY ordinal_position;
```

## Using it from Java

DuckDB runs inside your process, and its JDBC driver is available on Maven Central as `org.duckdb:duckdb_jdbc`. To DuckDB, friendly SQL is just SQL, so it works through plain JDBC with no extra API. Java text blocks keep the queries readable:

```java
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

public class TopRepPerCity {
    public static void main(String[] args) throws SQLException {
        // "jdbc:duckdb:" opens an in-memory database; use "jdbc:duckdb:sales.db" for a file.
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:");
             Statement stmt = conn.createStatement()) {

            stmt.execute("""
                CREATE OR REPLACE TABLE sales AS
                FROM (VALUES
                    ('Dublin', 'Ann',  120.0, 80.0),
                    ('Dublin', 'Ben',  200.0, 150.0),
                    ('Cork',   'Cara', 90.0,  60.0),
                    ('Cork',   'Dan',  310.0, 210.0),
                ) t(city, rep, sales_gross, sales_net)
                """);

            try (ResultSet rs = stmt.executeQuery("""
                    SELECT city, rep, sales_net
                    FROM sales
                    QUALIFY row_number() OVER (PARTITION BY city ORDER BY sales_net DESC) = 1
                    ORDER BY ALL
                    """)) {
                while (rs.next()) {
                    System.out.printf("%-7s %-5s %s%n",
                            rs.getString("city"), rs.getString("rep"), rs.getBigDecimal("sales_net"));
                }
            }
        }
    }
}
```

This prints Dan (Cork, 210.0) and Ben (Dublin, 150.0). Local data exploration, test fixtures, embedded reporting: wherever DuckDB is your analytics engine, the shorter queries come with no extra setup.

## The scorecard

| Feature | DuckDB | Standard SQL |
|---|---|---|
| Replace a table | `CREATE OR REPLACE TABLE` | `DROP TABLE`, then `CREATE TABLE` |
| Trailing commas | allowed | syntax error |
| Query without `SELECT` | `FROM t` | `SELECT * FROM t` |
| Column types | inferred from the data | declared by hand |
| List literal | `['a', 'b']` | `ARRAY['a', 'b']` |
| Percentage limit | `LIMIT 50%` | window functions in practice |
| Drop or swap `*` columns | `EXCLUDE` / `REPLACE` | list every column |
| Reuse an alias | same `SELECT` and `WHERE` | CTE or subquery |
| Regex column selection | `COLUMNS('sales_.*')` | list every column |
| `GROUP BY` / `ORDER BY` everything | `ALL` | list every column |
| Filtered aggregate | `FILTER (WHERE ...)` | `FILTER (WHERE ...)`, where supported |
| Union by column name | `UNION ALL BY NAME` | typed `NULL`s by hand |
| List transforms | comprehensions, lambdas | `ARRAY(SELECT ... FROM UNNEST(...))` |
| Pivot | `PIVOT ... ON city` | one aggregate per known value |
| Filter on a window function | `QUALIFY` | subquery with `WHERE` |
| Table profile | `SUMMARIZE` | hand-written aggregates |
| Table schema | `DESCRIBE` | `information_schema.columns` |

In every one of the nine comparisons, DuckDB gets the same result with less code, and usually with much less. It supports the good parts of the standard, such as `FILTER`, `DATE` literals and window functions, and then removes the repetition the standard leaves you with: listing columns, nesting subqueries and writing out pivot values by hand. The result is SQL that reads closer to the question you're asking.

## Further reading

- [Friendly SQL overview](https://duckdb.org/docs/2.0/sql/dialect/friendly_sql.html) in the DuckDB documentation
- [DuckDB Java (JDBC) client](https://duckdb.org/docs/2.0/clients/java/overview)
