---
title: "Filter, sort and load relations from the URL of your Spring Boot API with Spring Query Builder"
date: "2027-01-04"
description: "Your API clients write in the URL the filters, the sort and the related data they want. You declare once what is allowed; Spring Query Builder reads the rest."
authors:
  - "josias-mekontso"
image: "preview.jpg"
categories:
  - "Spring"
  - "Databases"
related_posts:
  - "jpa-stock-race-spring-tests"
  - "jooq-with-duckdb"
---

A client of your orders API wants the shipped orders of French customers whose freight is above 10, newest first, with the customer and the lines of each order. It writes the request in the URL:

```
GET /orders?filter[status]=SHIPPED&filter[country]=France&filter[freight][gt]=10&sort=-order_date&include=customer,details
```

Spring Query Builder reads that URL, checks it against what you declared, and builds the query: the conditions, the joins and the sort. You declare once what a URL may ask.

## What you get

The example of this article is the Northwind shop of the project repository: 12 orders placed by 5 customers. Its model and the names of its relations:

```mermaid
erDiagram
    ORDER }o--|| CUSTOMER : "customer"
    ORDER }o--o| EMPLOYEE : "employee"
    ORDER ||--o{ ORDER_DETAIL : "details"
    ORDER_DETAIL }o--|| PRODUCT : "product"

    ORDER {
        Integer id
        LocalDate orderDate
        LocalDate shippedDate
        OrderStatus status
        BigDecimal freight
    }
    CUSTOMER {
        String companyName
        String city "in the embedded Address"
        String country "in the embedded Address"
    }
    EMPLOYEE {
        String lastName
    }
    ORDER_DETAIL {
        Integer quantity
        BigDecimal unitPrice
    }
    PRODUCT {
        String name
    }
```

An order has one customer, at most one employee (the member of staff who handles it) and several lines; each line has one product. The city and the country are columns of the customer's table. With JPA, they sit in an `Address` that the `Customer` entity embeds, so their path is `customer.address.country`; with jOOQ, the city and the country are plain columns of the customer's table, so it is `customer.country`.

The URL of the introduction, part by part:

| In the URL | It asks for |
|---|---|
| `filter[status]=SHIPPED` | only the orders whose status is SHIPPED |
| `filter[country]=France` | only the orders of customers in France |
| `filter[freight][gt]=10` | only the orders whose freight is greater than 10: `gt` means "greater than" |
| `sort=-order_date` | newest first: `-` sorts in descending order |
| `include=customer,details` | each order with its customer and its lines |

It returns three orders, the `content` of a page: the controller answers with a `Page`, which also carries the total and the page number. In every answer of this article, `...` stands for the fields the URL did not ask about:

```json
[
  {"id": 8, "orderDate": "2026-05-02", "status": "SHIPPED", "freight": 45.30, "customer": {"country": "France", ...}, "details": [{"quantity": 30, ...}, {"quantity": 1, ...}], ...},
  {"id": 7, "orderDate": "2026-04-10", "status": "SHIPPED", "freight": 22.00, "customer": {"country": "France", ...}, "details": [{"quantity": 24, ...}, {"quantity": 8, ...}], ...},
  {"id": 3, "orderDate": "2026-02-20", "status": "SHIPPED", "freight": 12.50, "customer": {"country": "France", ...}, "details": [{"quantity": 5, ...}], ...}
]
```

The library builds the query and runs none: your repository does. The answers of this article come from the example of the repository, [`examples/northwind`](https://github.com/josias-mk/spring-query-builder/tree/main/examples/northwind), which runs on Spring Data JPA, with its tests. Its response class, [`OrderResponse`](https://github.com/josias-mk/spring-query-builder/blob/main/examples/northwind/src/main/java/com/example/northwind/order/OrderResponse.java), shows the customer as an object and the employee as a last name.

## What you write

You write one declaration: the list of what the URL may ask, the filters, the sorts and the relations. Its entries are the same whatever runs your queries; only the paths inside them change, as the second table below shows:

| Entry | What the client writes |
|---|---|
| `bind("status")` | `filter[status]=…` on the field `status` of an order |
| `bind("order_date")` | `filter[order_date]=…` on the field `orderDate` with JPA, `order_date` with jOOQ: the URL writes snake_case |
| `bind("country", path)` | `filter[country]=…`, compared with the country of the customer of the order; the path is the chain of fields from an order to the value, separated by dots |
| `.operators(GREATER_THAN)` | on `freight`, only equality and `gt` |
| `anyMatch("search", …)` | `filter[search]=…`, true when one of the listed fields contains the text |
| `custom("shipped", …)` | `filter[shipped]=…`, turned into a condition by a lambda you write |
| `bind("details_product", path)` | `include=details_product`: the lines of each order and the product of each line |
| `includable.count("details_count", path)` | `include=details_count`: the number of lines of each order |
| `includable.sum("quantity_total", path)` | `include=quantity_total`: the number of items of each order |
| `.defaultSort("-order_date")` | nothing: without `sort`, the newest orders come first |

Two things depend on your data access: the model the declaration starts from, and so the paths, and the way you run the query. The library has a module for Spring Data JPA and one for jOOQ:

| | Spring Data JPA | jOOQ |
|---|---|---|
| the declaration starts from | an entity: `Jpa.model(Order.class)` | a table: `Jooq.model(orders)` |
| the path of the country | `customer.address.country`, through the fields of the entities | `customer.country`, through the columns and the foreign keys |
| the path of the lines | `details`, the field of `Order` | `order_details`, the table that points to `orders` |
| your own condition | a `Specification` | a jOOQ `Condition` |
| you run the query with | `findAll(query.specification(), page)` | `query.selects()`, `query.filters()` and `query.orders()` in your `DSLContext` |

Both need `query-builder-web`, which reads the URL in your controller, and `@EnableQuerySupport` on your application:

```java
package com.example.northwind;

import io.github.josiasmk.querybuilder.web.EnableQuerySupport;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@EnableQuerySupport
public class NorthwindApplication {}
```

<details>
<summary>With Spring Data JPA: the code of the example</summary>

```kotlin
dependencies {
    implementation("io.github.josias-mk:query-builder-jpa:0.2.1")
    implementation("io.github.josias-mk:query-builder-web:0.2.1")
}
```

The simplest place for the declaration is a method of the repository of the entity:

```java
package com.example.northwind.order;

import static io.github.josiasmk.querybuilder.QueryDeclaration.anyMatch;
import static io.github.josiasmk.querybuilder.QueryDeclaration.bind;
import static io.github.josiasmk.querybuilder.condition.Operator.GREATER_THAN;
import static io.github.josiasmk.querybuilder.filter.FilterRules.contains;
import static io.github.josiasmk.querybuilder.jpa.Jpa.custom;
import static io.github.josiasmk.querybuilder.jpa.Jpa.includable;

import io.github.josiasmk.querybuilder.QueryDeclaration;
import io.github.josiasmk.querybuilder.jpa.Jpa;
import io.github.josiasmk.querybuilder.jpa.Query;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

interface OrderRepository extends JpaRepository<Order, Integer>, JpaSpecificationExecutor<Order> {

    default QueryDeclaration<Order, Query<Order>> declaration() {
        Specification<Order> shipped = (order, query, cb) -> cb.equal(order.get("status"), OrderStatus.SHIPPED);
        return QueryDeclaration.of(Jpa.model(Order.class))
                .filterables(
                        bind("status"),
                        bind("order_date"),
                        bind("shipped_date"),
                        bind("freight").operators(GREATER_THAN),
                        bind("country", "customer.address.country"),
                        bind("city", "customer.address.city"),
                        bind("product", "details.product.name"),
                        bind("quantity", "details.quantity"),
                        anyMatch("search", contains("customer.companyName"), contains("employee.lastName")),
                        custom("place", new PlaceFilter()),
                        custom("shipped", (Boolean isShipped) -> isShipped ? shipped : Specification.not(shipped)))
                .sortables(
                        bind("order_date"),
                        bind("freight"))
                .includables(
                        bind("customer"),
                        bind("employee"),
                        bind("details"),
                        bind("details_product", "details.product"),
                        includable.count("details_count", "details"),
                        includable.sum("quantity_total", "details.quantity"))
                .defaultSort("-order_date")
                .build();
    }
}
```

`PlaceFilter`, the class behind `filter[place]`, is shown in [Your own filter](#your-own-filter).

The controller receives the URL already read, as a `Query<Order>`:

```java
package com.example.northwind.order;

import io.github.josiasmk.querybuilder.jpa.Query;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OrderController {

    private final OrderService orders;

    OrderController(OrderService orders) {
        this.orders = orders;
    }

    @GetMapping("/orders")
    Page<OrderResponse> index(Query<Order> query, Pageable pageable) {
        return orders.search(query, pageable);
    }
}
```

The service gives the `Specification` of `query` to Spring Data:

```java
package com.example.northwind.order;

import io.github.josiasmk.querybuilder.jpa.Query;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class OrderService {

    private final OrderRepository orders;

    OrderService(OrderRepository orders) {
        this.orders = orders;
    }

    Page<OrderResponse> search(Query<Order> query, Pageable pageable) {
        PageRequest page = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
        return orders.findAll(query.specification(), page).map(OrderResponse::from);
    }
}
```

`query.specification()` carries the condition, the joins and the `ORDER BY` of `sort=-order_date`. The `Pageable` supplies only the page. Spring Data also copies the `sort` parameter into the `Pageable`, and `-order_date` is not a field of `Order`, so passing the `Pageable` as it is would make `findAll` fail. The service builds its own `PageRequest` from the page number and the size, and leaves the sort to the `Specification`.

The page size comes from the `Pageable`. In the example, `application.properties` renames the size parameter with `spring.data.web.pageable.size-parameter=paginate`, so a page of two orders is `paginate=2`.

</details>

<details>
<summary>With jOOQ</summary>

```kotlin
dependencies {
    implementation("io.github.josias-mk:query-builder-jooq:0.2.1")
    implementation("io.github.josias-mk:query-builder-web:0.2.1")
}
```

jOOQ has no Spring Data repository: the declaration is a method of a class of yours, here `OrderRepository`. It starts from the table `orders`, and its paths follow the columns and the foreign keys: the column `customer_id` gives `customer`, and the table `order_details`, which points to `orders`, gives the lines. The controller says which table it reads with `@Declaration("orders")`.

```java
package com.example.northwind.order;

import static io.github.josiasmk.querybuilder.QueryDeclaration.anyMatch;
import static io.github.josiasmk.querybuilder.QueryDeclaration.bind;
import static io.github.josiasmk.querybuilder.condition.Operator.GREATER_THAN;
import static io.github.josiasmk.querybuilder.filter.FilterRules.contains;
import static io.github.josiasmk.querybuilder.jooq.Jooq.custom;
import static io.github.josiasmk.querybuilder.jooq.Jooq.includable;

import io.github.josiasmk.querybuilder.Declaration;
import io.github.josiasmk.querybuilder.QueryDeclaration;
import io.github.josiasmk.querybuilder.jooq.Jooq;
import io.github.josiasmk.querybuilder.jooq.Query;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Result;
import org.jooq.Table;

class OrderRepository {

    private final DSLContext dsl;
    private final Table<Record> orders;

    private final Table<?> customers;

    @SuppressWarnings("unchecked")
    OrderRepository(DSLContext dsl) {
        this.dsl = dsl;
        this.orders = (Table<Record>) dsl.meta().getTables("orders").get(0);
        this.customers = dsl.meta().getTables("customers").get(0);
    }

    @Declaration
    QueryDeclaration<Record, Query<Record>> declaration() {
        Field<String> status = orders.field("status", String.class);
        return QueryDeclaration.of(Jooq.model(orders))
                .filterables(
                        bind("status"),
                        bind("order_date"),
                        bind("shipped_date"),
                        bind("freight").operators(GREATER_THAN),
                        bind("country", "customer.country"),
                        bind("city", "customer.city"),
                        bind("product", "order_details.product.name"),
                        bind("quantity", "order_details.quantity"),
                        anyMatch("search", contains("customer.company_name"), contains("employee.last_name")),
                        custom("place", new PlaceFilter(orders, customers)),
                        custom("shipped", (Boolean shipped) -> shipped ? status.eq("SHIPPED") : status.ne("SHIPPED")))
                .sortables(
                        bind("order_date"),
                        bind("freight"))
                .includables(
                        bind("customer"),
                        bind("employee"),
                        bind("details", "order_details"),
                        bind("details_product", "order_details.product"),
                        includable.count("details_count", "order_details"),
                        includable.sum("quantity_total", "order_details.quantity"))
                .defaultSort("-order_date")
                .build();
    }

    Result<Record> findAll(Query<Record> query, int size) {
        return dsl.select(query.selects()).from(orders)
                .where(query.filters()).orderBy(query.orders()).limit(size).fetch();
    }
}
```

`selects()` gives the columns to read, with the relations asked by `include`; `filters()` the condition of the filters; `orders()` the sort. The jOOQ module needs Java 21 and is tested with jOOQ 3.21.

The controller, with jOOQ:

```java
package com.example.northwind.order;

import io.github.josiasmk.querybuilder.Declaration;
import io.github.josiasmk.querybuilder.jooq.Query;
import java.util.List;
import org.jooq.Record;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OrderController {

    private final OrderRepository orders;

    OrderController(OrderRepository orders) {
        this.orders = orders;
    }

    @GetMapping("/orders")
    List<OrderResponse> index(@Declaration("orders") Query<Record> query) {
        return orders.findAll(query, 20).map(OrderResponse::from);
    }
}
```

`PlaceFilter`, the class behind `filter[place]`, is shown in [Your own filter](#your-own-filter).

</details>

`filter[search]=ha` looks for "ha" in the name of the customer and in the name of the employee:

```
GET /orders?filter[search]=ha&include=customer,employee
```

```json
[
  {"id": 11, "customer": {"companyName": "Alfreds Futterkiste", ...}, "employee": "Buchanan", ...},
  {"id": 10, "customer": {"companyName": "Hanari Carnes", ...}, "employee": "Davolio", ...},
  {"id": 8, "customer": {"companyName": "100% Fruit_Market", ...}, "employee": "Buchanan", ...},
  {"id": 6, "customer": {"companyName": "Ernst Handel", ...}, ...},
  {"id": 5, "customer": {"companyName": "Ernst Handel", ...}, "employee": "King", ...}
]
```

Orders 10, 6 and 5 match by their customer, orders 11 and 8 by their employee. Order 6 is cancelled and has no employee, so its answer has no `employee` field.

That is all the code. Every filter, sort and relation below comes from the declaration above.

## Operators

`filter[name]=value` compares with "equal". To compare otherwise, the client writes the operator in brackets after the name: `filter[name][operator]=value`. The operators a field accepts depend on its type:

| Type of the field | Operators |
|---|---|
| text | `eq`, `ne`, `in`, `null`, `contains`, `starts`, `ends`, `exact` |
| number, date | `eq`, `ne`, `in`, `gt`, `gte`, `lt`, `lte`, `between`, `null` |
| enum, boolean | `eq`, `ne`, `in`, `null` |

You declare nothing for that. `.operators(…)` narrows a field when you want fewer: `.operators(GREATER_THAN)` leaves `freight` with equality and `gt`, and `filter[freight][lt]=30` answers with a 400 error that lists `allowed: eq, gt`. On a text, `eq`, `ne`, `in`, `contains`, `starts` and `ends` ignore upper and lower case: `filter[country]=france` returns the same orders as `filter[country]=France`. `exact` does not decide that itself: it compares as the database does, so PostgreSQL tells `France` from `france` and MySQL does not.

`between` on a date:

```
GET /orders?filter[order_date][between]=2026-02-01,2026-03-31
[
  {"id": 5, "orderDate": "2026-03-15", ...},
  {"id": 4, "orderDate": "2026-03-03", ...},
  {"id": 3, "orderDate": "2026-02-20", ...},
  {"id": 2, "orderDate": "2026-02-05", ...}
]
```

`in` on an enum:

```
GET /orders?filter[status][in]=NEW,CANCELLED
[
  {"id": 12, "status": "NEW", ...},
  {"id": 9, "status": "NEW", ...},
  {"id": 6, "status": "CANCELLED", ...},
  {"id": 4, "status": "NEW", ...}
]
```

`starts` on a text, through the customer:

```
GET /orders?filter[city][starts]=ly&include=customer
[
  {"id": 9, "customer": {"city": "Lyon", ...}, ...},
  {"id": 8, "customer": {"city": "Lyon", ...}, ...},
  {"id": 7, "customer": {"city": "Lyon", ...}, ...}
]
```

`gt` on a number:

```
GET /orders?filter[freight][gt]=30
[
  {"id": 12, "freight": 70.00, ...},
  {"id": 10, "freight": 33.10, ...},
  {"id": 8, "freight": 45.30, ...},
  {"id": 5, "freight": 140.00, ...},
  {"id": 2, "freight": 61.02, ...}
]
```

`null` on a date:

```
GET /orders?filter[shipped_date][null]=true
[
  {"id": 12, "shippedDate": null, ...},
  {"id": 9, "shippedDate": null, ...},
  {"id": 6, "shippedDate": null, ...},
  {"id": 4, "shippedDate": null, ...}
]
```

## Your own filter

When no `bind` fits, you write the condition yourself. `custom("shipped", …)` receives the value of the URL, already turned into a `Boolean` (`filter[shipped]=1` gives `true`), and returns a condition of your tool, a `Specification` with JPA and a `Condition` with jOOQ:

| | The condition of `filter[shipped]` |
|---|---|
| Spring Data JPA | `(Boolean isShipped) -> isShipped ? shipped : Specification.not(shipped)`, with `shipped` a `Specification` on the status |
| jOOQ | `(Boolean shipped) -> shipped ? status.eq("SHIPPED") : status.ne("SHIPPED")`, with `status` the field of the table |

Both declarations above hold this lambda. The answer:

```
GET /orders?filter[shipped]=1
[
  {"id": 11, "status": "SHIPPED", ...},
  {"id": 10, "status": "SHIPPED", ...},
  {"id": 8, "status": "SHIPPED", ...},
  {"id": 7, "status": "SHIPPED", ...},
  {"id": 5, "status": "SHIPPED", ...},
  {"id": 3, "status": "SHIPPED", ...},
  {"id": 2, "status": "SHIPPED", ...},
  {"id": 1, "status": "SHIPPED", ...}
]
```

A filter can also be a class, which reads the text of the URL (`convert`), checks the value (`validate`) and turns it into a condition (`condition`). With JPA it implements `JpaFilterQuery` and returns a `Specification`; with jOOQ it implements `JooqFilterQuery` and returns a `Condition`. You give an instance to `custom`, as any filter of yours.

Both declarations above hold one: `custom("place", …)`. `filter[place]=France:Lyon` asks for the orders of customers in Lyon, France, in one value. Both `PlaceFilter` read and check the value the same way; only their `condition` method differs, a `Specification` with JPA and a `Condition` with jOOQ.

With JPA:

```java
package com.example.northwind.order;

import io.github.josiasmk.querybuilder.jpa.JpaFilterQuery;
import org.springframework.data.jpa.domain.Specification;

final class PlaceFilter implements JpaFilterQuery<Order, PlaceFilter.Place> {

    record Place(String country, String city) {}

    @Override
    public Place convert(String raw) {
        String[] parts = raw.split(":", 2);
        if (parts.length != 2) {
            throw new IllegalArgumentException("expected country:city, for example France:Lyon");
        }
        return new Place(parts[0], parts[1]);
    }

    @Override
    public void validate(Place place) {
        if (place.country().isBlank() || place.city().isBlank()) {
            throw new IllegalArgumentException("expected country:city, for example France:Lyon");
        }
    }

    @Override
    public Specification<Order> condition(Place place) {
        return (order, query, cb) -> cb.and(
                cb.equal(order.get("customer").get("address").get("country"), place.country()),
                cb.equal(order.get("customer").get("address").get("city"), place.city()));
    }
}
```

With jOOQ, the condition keeps the orders whose customer is in that city of that country:

```java
package com.example.northwind.order;

import io.github.josiasmk.querybuilder.jooq.JooqFilterQuery;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

final class PlaceFilter implements JooqFilterQuery<PlaceFilter.Place> {

    record Place(String country, String city) {}

    private final Field<String> customerId;
    private final Table<?> customers;

    PlaceFilter(Table<Record> orders, Table<?> customers) {
        this.customerId = orders.field("customer_id", String.class);
        this.customers = customers;
    }

    @Override
    public Place convert(String raw) {
        String[] parts = raw.split(":", 2);
        if (parts.length != 2) {
            throw new IllegalArgumentException("expected country:city, for example France:Lyon");
        }
        return new Place(parts[0], parts[1]);
    }

    @Override
    public void validate(Place place) {
        if (place.country().isBlank() || place.city().isBlank()) {
            throw new IllegalArgumentException("expected country:city, for example France:Lyon");
        }
    }

    @Override
    public Condition condition(Place place) {
        return customerId.in(DSL.select(customers.field("id", String.class)).from(customers).where(
                customers.field("country", String.class).eq(place.country())
                        .and(customers.field("city", String.class).eq(place.city()))));
    }
}
```

The answer:

```
GET /orders?filter[place]=France:Lyon&include=customer
[
  {"id": 9, "customer": {"city": "Lyon", ...}, ...},
  {"id": 8, "customer": {"city": "Lyon", ...}, ...},
  {"id": 7, "customer": {"city": "Lyon", ...}, ...}
]
```

A value that `convert` refuses answers with a 422 error and its message:

```
GET /orders?filter[place]=Lyon
{"status": 422, "parameter": "filter.place", "detail": "expected country:city, for example France:Lyon", ...}
```

## Relations

By default the API loads no relation, so a call without `include` stays cheap. With `include=details`, each order comes with all its lines, as in the introduction; `include=details_product` also loads the product of each line.

Loading the lines does not break the paging. Order 2 has three lines: a SQL join would return it three times, and a page of two joined rows could hold only part of an order. The library loads the lines in a separate query, so `paginate=2` (the name the example gives to the page size) returns two whole orders, whatever their number of lines. A page with `include=details` costs three queries: the page, the total (the count of all the matching orders, for the page counter), and the lines of the orders on the page; `include=details_product` costs three as well.

### Values computed for each order

`include=details_count,quantity_total` adds the number of lines and the number of items to each order, computed by the database. The example reads them through its second endpoint, [`/orders/columns`](https://github.com/josias-mk/spring-query-builder/blob/main/examples/northwind/src/main/java/com/example/northwind/order/OrderColumnsController.java), which answers with rows of columns; `fields=id` limits the columns to read to `id`:

```
GET /orders/columns?fields=id&include=details_count,quantity_total&sort=order_date
[
  {"id": 1, "details_count": 2, "quantity_total": 14},
  {"id": 2, "details_count": 3, "quantity_total": 31},
  {"id": 3, "details_count": 1, "quantity_total": 5},
  ...
]
```

### Filter through a relation: `some`, `none`, `every`

An order has several lines, so the client says how many of its lines must match: `some`, `none` or `every`. The word is required: `filter[product]=Chai` alone answers with a 400 error that lists `allowed: every, none, some`.

`some`: at least one line matches. Each order below has a Chai line:

```
GET /orders?filter[product][some]=Chai&include=details_product
[
  {"id": 11, "details": [{"product": "Chai", ...}, {"product": "Aniseed Syrup", ...}], ...},
  {"id": 7, "details": [{"product": "Chai", ...}, {"product": "Aniseed Syrup", ...}], ...},
  {"id": 4, "details": [{"product": "Chai", ...}, {"product": "Soy Sauce", ...}], ...},
  {"id": 1, "details": [{"product": "Chai", ...}, {"product": "Ikura", ...}], ...}
]
```

`none`: no line matches. No order below has a Chai line:

```
GET /orders?filter[product][none]=Chai&include=details_product
[
  {"id": 12, "details": [{"product": "Sir Rodney's Marmalade", ...}, {"product": "Konbu", ...}], ...},
  {"id": 10, "details": [{"product": "Soy Sauce", ...}], ...},
  {"id": 9, "details": [{"product": "Ikura", ...}, {"product": "Carnarvon Tigers", ...}, {"product": "Chang", ...}], ...},
  {"id": 8, "details": [{"product": "Konbu", ...}, {"product": "Sir Rodney's Marmalade", ...}], ...},
  {"id": 6, "details": [{"product": "Chang", ...}], ...},
  {"id": 5, "details": [{"product": "Carnarvon Tigers", ...}, {"product": "Sir Rodney's Marmalade", ...}, {"product": "Ikura", ...}], ...},
  {"id": 3, "details": [{"product": "Aniseed Syrup", ...}], ...},
  {"id": 2, "details": [{"product": "Chang", ...}, {"product": "Konbu", ...}, {"product": "Carnarvon Tigers", ...}], ...}
]
```

`every`: all the lines match. Every line of the two orders below has more than 5 items:

```
GET /orders?filter[quantity][every][gt]=5&include=details_product
[
  {"id": 10, "details": [{"product": "Soy Sauce", "quantity": 10, ...}], ...},
  {"id": 7, "details": [{"product": "Chai", "quantity": 24, ...}, {"product": "Aniseed Syrup", "quantity": 8, ...}], ...}
]
```

Several `some` filters on the same relation must be true on one line. The URL below asks for the orders that have one line with more than 5 and fewer than 10 items:

```
GET /orders?filter[quantity][some][gt]=5&filter[quantity][some][lt]=10&include=details_product
[
  {"id": 7, "details": [{"product": "Chai", "quantity": 24, ...}, {"product": "Aniseed Syrup", "quantity": 8, ...}], ...},
  {"id": 5, "details": [{"product": "Carnarvon Tigers", "quantity": 4, ...}, {"product": "Sir Rodney's Marmalade", "quantity": 2, ...}, {"product": "Ikura", "quantity": 6, ...}], ...},
  {"id": 4, "details": [{"product": "Chai", "quantity": 3, ...}, {"product": "Soy Sauce", "quantity": 6, ...}], ...}
]
```

Order 7 has a line of 8 items, and orders 5 and 4 each have a line of 6. Order 2 is not returned: its lines have 10, 20 and 1 items, so it has a line above 5 and another below 10, but no single line between them.

## Install and status

- **Coordinates:** group `io.github.josias-mk`, artifact `query-builder-jpa` or `query-builder-jooq`, plus `query-builder-web` (the Java packages start with `io.github.josiasmk.querybuilder`).
- **Version:** 0.2.1, on Maven Central. Tested with Spring Boot 4.1 on PostgreSQL and MySQL; Java 17 or later with JPA, Java 21 with jOOQ.
- **What it reads:** the filters, the sort, the relations, and values computed for each order, such as the number of its lines (`count`, `sum`, `min`, `max`, `avg`, `exists`: see the documentation).
- **What it does not read:** the page and its size. Your code passes them to the query: a `Pageable` with Spring Data, a `limit` with jOOQ.
- **A name that is not in the declaration** answers with a 400 error and the list of what is allowed.

The code, the documentation and the issue tracker are on [GitHub](https://github.com/josias-mk/spring-query-builder), and the documentation is at [josias-mk.github.io/spring-query-builder](https://josias-mk.github.io/spring-query-builder/). The project is Apache 2.0. If you try it on a real codebase, the issue tracker is the place to tell me what is missing.

<details>
<summary>The data of the example: the 12 orders</summary>

| order | order_date | status | freight | customer | city | country | employee | product × quantity |
|---|---|---|---|---|---|---|---|---|
| 1 | 10 Jan | SHIPPED | 29.46 | Alfreds Futterkiste | Berlin | Germany | Suyama | Chai × 12<br>Ikura × 2 |
| 2 | 5 Feb | SHIPPED | 61.02 | Alfreds Futterkiste | Berlin | Germany | King | Chang × 10<br>Konbu × 20<br>Carnarvon Tigers × 1 |
| 3 | 20 Feb | SHIPPED | 12.50 | Bon app' | Marseille | France | Suyama | Aniseed Syrup × 5 |
| 4 | 3 Mar | NEW | 8.75 | Bon app' | Marseille | France | Davolio | Chai × 3<br>Soy Sauce × 6 |
| 5 | 15 Mar | SHIPPED | 140.00 | Ernst Handel | Graz | Austria | King | Carnarvon Tigers × 4<br>Sir Rodney's Marmalade × 2<br>Ikura × 6 |
| 6 | 1 Apr | CANCELLED | none | Ernst Handel | Graz | Austria | none | Chang × 1 |
| 7 | 10 Apr | SHIPPED | 22.00 | 100% Fruit_Market | Lyon | France | Davolio | Chai × 24<br>Aniseed Syrup × 8 |
| 8 | 2 May | SHIPPED | 45.30 | 100% Fruit_Market | Lyon | France | Buchanan | Konbu × 30<br>Sir Rodney's Marmalade × 1 |
| 9 | 20 May | NEW | 19.99 | 100% Fruit_Market | Lyon | France | King | Ikura × 3<br>Carnarvon Tigers × 2<br>Chang × 4 |
| 10 | 11 Jun | SHIPPED | 33.10 | Hanari Carnes | Rio de Janeiro | Brazil | Davolio | Soy Sauce × 10 |
| 11 | 1 Jul | SHIPPED | 5.00 | Alfreds Futterkiste | Berlin | Germany | Buchanan | Chai × 5<br>Aniseed Syrup × 2 |
| 12 | 15 Jul | NEW | 70.00 | Bon app' | Marseille | France | Suyama | Sir Rodney's Marmalade × 1<br>Konbu × 10 |

</details>
