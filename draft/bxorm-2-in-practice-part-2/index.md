---
title: "Hibernate ORM 7.4 in BoxLang, Part 2: Modeling Entities and Relationships"
date: "2026-01-01"
description: "Build a Hibernate-backed domain model in BoxLang with BxORM 2: identifiers, timestamps, soft delete, relationships, cascades and fetch strategies."
authors: ["luis-majano"]
image: "cover.jpg"
categories: ["BoxLang", "JDK21", "Databases"]
canonical: "https://www.ortussolutions.com/blog/bxorm-2-in-practice-part-2-modeling-customers-orders-and-items"
---

In [Part 1](https://www.ortussolutions.com/blog/bxorm-2-in-practice-part-1-your-first-entity-in-five-minutes) we saved and loaded a single `Customer`. Real apps have relationships, rules and history. In this post we model the whole shop with annotations on plain BoxLang classes, and we pick up the modeling features BxORM 2 adds on top of Hibernate 7.

**BxORM 2 in Practice:** [Part 1: Your first entity](https://www.ortussolutions.com/blog/bxorm-2-in-practice-part-1-your-first-entity-in-five-minutes) · Part 2: Modeling entities and relationships (this article)

Here is the model we are building:

![Entity model: Customer has many Orders, Order has many OrderItems, and Product has a many-to-many association with Tag](entity-model.png)

The diagram illustrates the association structure. Because Customer uses soft delete, the Order-to-Customer association in the code below is fetched eagerly rather than using the lazy proxy shown in the diagram.

---

## Ids and Generators

Every entity needs an id. Declare it with `@fieldtype( "id" )` and pick a generator:

| Generator | Use it for |
| --- | --- |
| `native` | The database's own strategy: identity on MySQL, MariaDB and SQL Server, a sequence on PostgreSQL and Oracle |
| `identity` | An auto-increment column |
| `sequence` | A named database sequence, set with `@sequence( "name" )` |
| `uuid` or `uuid2` | A UUID as a 32-character hex string |
| `uuid7` | A time-ordered UUID as a 36-character string with hyphens (requires BxORM 2.1 or later) |
| `assigned` | You set the id yourself before saving. This is the default |
| `increment` | A simple counter. Don't use it in clusters |

Any other value is treated as the class name of a custom Java generator.

For assigned ids, mark the property `@update( false )` so the key can't change. If your assigned id is numeric and starts at `0`, tell Hibernate which value means "unsaved":

```javascript
@fieldtype( "id" )
@ormtype( "integer" )
@generator( "assigned" )
@update( false )
@unsavedValue( 0 )
property id;
```

> BxORM generates a Java facade class for every entity, and Hibernate maps it like a POJO. That is what unlocks `uuid` and every other id generator, composite keys, single-table and joined inheritance, `binary` properties and value collections.

## Types Without Casting

BoxLang is dynamic. JDBC is not. BxORM bridges the two with a converter on every property, so values turn into the right JDBC type on the way in and back into BoxLang values on the way out. You write no casting code.

Set the database type with `@ormtype`. The aliases you already know still work:

| Use | `ormtype` values |
| --- | --- |
| Text | `string`, `varchar`, `text`, `clob` |
| Whole numbers | `integer`, `int`, `long`, `biginteger` |
| Decimals | `bigdecimal`, `double`, `float` |
| Booleans | `boolean`, `yesno`, `truefalse` |
| Dates and times | `timestamp`, `date`, `datetime`, `time` |
| Binary | `binary`, `blob` |

Use `bigdecimal` for money. It maps to Java's `BigDecimal`, which allows decimal values to be stored without binary floating-point rounding. Use decimal-safe arithmetic when calculating monetary values.

## The Customer, Upgraded

Replace the `Customer.bx` entity from Part 1 with the following model. Use a development database as you follow these examples and create all the entity files before starting the application, since they refer to one another.

```javascript
@persistent
@table( "customers" )
@softDelete
@defaultSort( "name" )
class {

    @fieldtype( "id" )
    @generator( "native" )
    @ormtype( "integer" )
    property id;

    @notnull
    property name;

    @unique
    property email;

    @ormtype( "timestamp" )
    @autoTimestamp( "create" )
    property createdDate;

    @ormtype( "timestamp" )
    @autoTimestamp( "update" )
    property updatedDate;

    @fieldtype( "one-to-many" )
    @cfc( "Order" )
    @fkcolumn( "customer_id" )
    @inverse
    @lazy
    @singularName( "order" )
    property orders;
}
```

### Automatic timestamps

`@autoTimestamp( "create" )` sets a value once on insert. `@autoTimestamp( "update" )` sets it on insert and on every update. The value comes from the JVM clock at flush time, and no event handler is required.

One thing to remember: bulk statements such as criteria `updateAll()` bypass entities, so they do not set these properties.

### Soft delete

Add `@softDelete` and `entityDelete()` marks the row as deleted instead of removing it. Normal ORM reads skip deleted rows. Create a separate customer for this demonstration, so we do not delete the customer used later in the tutorial.

```javascript
import models.Customer

transaction {
    var demoCustomer = entityNew( "Customer", {
        name  : "Soft Delete Demo",
        email : "deleted-" & createUUID() & "@example.com"
    } )
    entitySave( demoCustomer )
}
var deletedId = demoCustomer.getId()

transaction {
    entityDelete( Customer::getOrFail( deletedId ) )
}

Customer::get( deletedId ) // null, the row is still in the table
```

The default column is `deleted`. Use `@softDelete( "active" )` for an `active` column or `@softDelete( "timestamp" )` for a deletion timestamp. To name that timestamp column `archived_at`, combine the timestamp mode with `@softDeleteColumn( "archived_at" )`. On an inheritance hierarchy, declare soft delete only on the root entity. A soft-deleted row remains in the table, so its unique email can still prevent a new row from using that address.

### Constraints and defaults

| Annotation | Effect |
| --- | --- |
| `@notnull` | Not-null constraint |
| `@unique` | Unique constraint |
| `@uniquekey( "name" )` | Properties sharing a name form one multi-column unique constraint |
| `@index( "name" )` | Properties sharing a name form one multi-column index |
| `@dbDefault( "'pending'" )` | A database default. Quote string and date values |
| `@length( 100 )` | String length |
| `@scale( 2 )`, `@precision( 10 )` | Decimal scale and precision |
| `@formula( "..." )` | A computed read-only property defined by a SQL expression |

### Entity-level controls

* **`@where( "deleted_flag = 0" )`** adds a raw SQL condition to every query on the entity. Use column names, not property names.
* **`@defaultSort( "lastName, firstName desc" )`** orders loads when the caller gives no order.
* **`@optimisticLock( "version" )`** selects version-based optimistic locking; map a version property with `@fieldtype( "version" )`. More in Part 4.
* **`@dynamicInsert`** omits null columns from INSERT statements, while **`@dynamicUpdate`** includes only changed columns in UPDATE statements.
* **`@readOnly`** marks the table read-only.

## Relationships

Relationships are declared on the "left" entity with `@fieldtype`, the target with `@cfc`, and the foreign key with `@fkcolumn`.

### Many-to-one: an Order belongs to a Customer

```javascript
@persistent
@table( "orders" )
class {

    @fieldtype( "id" )
    @generator( "native" )
    property id;

    @dbDefault( "'pending'" )
    property status;

    @ormtype( "bigdecimal" )
    property total;

    @ormtype( "timestamp" )
    @autoTimestamp( "create" )
    property placedDate;

    @fieldtype( "many-to-one" )
    @cfc( "Customer" )
    @fkcolumn( "customer_id" )
    @lazy( false )
    property customer;

    @fieldtype( "one-to-many" )
    @cfc( "OrderItem" )
    @fkcolumn( "order_id" )
    @inverse
    @cascade( "all" )
    @lazy
    @singularName( "item" )
    property items;
}
```

The customer is fetched eagerly here because Hibernate must check the soft-delete state of the associated row. Lazy proxies are useful for to-one associations whose targets do not have this restriction. See the [Hibernate ORM discussion of soft delete and lazy loading](https://discourse.hibernate.org/t/soft-delete-issue/9839/3).

And the item, which owns the foreign key back to its order:

```javascript
@persistent
@table( "order_items" )
class {

    @fieldtype( "id" )
    @generator( "native" )
    property id;

    property sku;

    @ormtype( "integer" )
    property quantity;

    @ormtype( "bigdecimal" )
    property price;

    @fieldtype( "many-to-one" )
    @cfc( "Order" )
    @fkcolumn( "order_id" )
    property order;
}
```

### Many-to-many: products and tags

```javascript
@persistent
@table( "products" )
class {

    @fieldtype( "id" )
    @generator( "native" )
    property id;

    @unique
    property sku;

    property name;

    @ormtype( "bigdecimal" )
    property price;

    @ormtype( "integer" )
    property stock;

    @fieldtype( "many-to-many" )
    @cfc( "Tag" )
    @linktable( "product_tags" )
    @singularName( "tag" )
    property tags;
}
```

`@linktable` is required and names the join table. A matching `Tag` entity with an `id` and a unique `name` completes the pair. Save it as `models/Tag.bx`:

```javascript
@persistent
@table( "tags" )
class {

    @fieldtype( "id" )
    @generator( "native" )
    @ormtype( "integer" )
    property id;

    @unique
    property name;
}
```

### One-to-one

```javascript
@fieldtype( "one-to-one" )
@cfc( "Address" )
@lazy( false )
property address;
```

Use `@constrained` for a shared-primary-key one-to-one, where the associated row must exist.

## Cascade, Lazy and Fetch

Three annotations control how relationships behave. Know them and you avoid most ORM surprises.

**`@cascade`** says which operations flow from parent to child. Combine values with commas, such as `"save-update,delete"`.

| Value | Propagates |
| --- | --- |
| `none` | Nothing (default) |
| `all` | Everything below |
| `save-update` | Save and merge |
| `delete` | Delete |
| `refresh`, `evict`, `lock`, `merge`, `persist` | The matching operation |

Use `all` and `delete` carefully on large collections.

**`@lazy`** says when related data loads.

| Value | Behavior |
| --- | --- |
| `false` | Load with the owner |
| `true` | Load on first access |
| `proxy` | A to-one proxy loaded when first used, when the target supports lazy loading |

Mark to-many collections `@lazy`. A customer with ten thousand orders should not load them all on every `get()`.

**`@fetch`** says how. `select` (the default) uses a separate query, and `join` uses a SQL join in the same query. Choose `join` when you always need the association together with its owner. Join fetching is eager even if lazy loading is configured, and joining large collections can multiply the result rows.

A few more helpers on collections:

* `@orderBy( "placedDate desc" )` orders a collection when it loads
* `@where( "..." )` filters a collection with fixed SQL
* `@batchsize( 25 )` overrides the default fetch batch size of 16
* `@onDelete( "cascade" )` on a many-to-one generates `ON DELETE CASCADE` in the database
* `@singularName( "item" )` gives you `addItem()`, `hasItem()` and `removeItem()` instead of plural names

## Inheritance in One Paragraph

BxORM supports single-table and joined inheritance through `@discriminatorColumn`, `@discriminatorValue` and `@joinColumn`. Put shared columns such as audit timestamps on a parent marked `@mappedSuperClass` and they fold into each subclass's table. The [Entities](https://bxorm.ortusbooks.com/modeling/entities) docs and lesson 13 of the [course](https://bxorm.boxlang.io/course/) cover it in depth.

## Use the Model

Create a new customer and an order in one transaction. This example does not depend on an ID from Part 1 or on the soft-deleted demonstration customer above. Set the order status explicitly; a database default applies only if the column is omitted from the INSERT.

```javascript
import models.Customer
import models.Order
import models.OrderItem

transaction {
    var customer = entityNew( "Customer", {
        name  : "Order Demo",
        email : "order-" & createUUID() & "@example.com"
    } )
    entitySave( customer )

    var order = entityNew( "Order", {
        customer : customer,
        status   : "pending",
        total    : 59.98
    } )

    var item = entityNew( "OrderItem", { sku : "MUG-01", quantity : 2, price : 29.99 } )
    item.setOrder( order )
    order.addItem( item )

    entitySave( order ) // the item is saved too, thanks to @cascade
}
```

Because `Order` declares `@cascade( "all" )` on its items, saving the order saves its items. The order references its customer through the owning many-to-one association, and the item references its order through `setOrder()`. The items collection is lazy; the customer association is eager because Customer uses soft delete.

## Peek Behind the Curtain

Curious what BxORM generated for an entity? Turn on `savemapping : true` in `ormSettings` and it writes each Hibernate mapping beside the entity file. In Part 5 we also meet the `bxorm` command line, which can print every mapping.

## What's Next

You now have a full domain model with timestamps, soft delete, relationships and sensible loading. In **Part 3** we query it: HQL that is case-insensitive, fluent criteria queries, paging, entities as structs and streaming results.

* Docs: [Entities](https://bxorm.ortusbooks.com/modeling/entities), [Properties](https://bxorm.ortusbooks.com/modeling/properties), [Identifiers](https://bxorm.ortusbooks.com/modeling/identifiers), [Relationships](https://bxorm.ortusbooks.com/modeling/relationships) and [Type Conversion](https://bxorm.ortusbooks.com/modeling/type-conversion)
* Course: [Learn BxORM](https://bxorm.boxlang.io/course/), lessons 3, 6 and 13

*Originally published on the [Ortus Solutions blog](https://www.ortussolutions.com/blog/bxorm-2-in-practice-part-2-modeling-customers-orders-and-items).*
