---
title: "Getting Started with Hibernate ORM 7.4 in BoxLang: Your First Entity in Five Minutes"
date: "2026-12-30"
description: "The first BxORM 2 tutorial covers Hibernate-powered persistence in BoxLang: datasource configuration, entity mapping, CRUD, transactions, and static entity helpers."
authors:
  - "luis-majano"
image: "cover.jpg"
categories:
  - "BoxLang"
  - "JDK21"
  - "Databases"
canonical: "https://www.ortussolutions.com/blog/bxorm-2-in-practice-part-1-your-first-entity-in-five-minutes"
related_posts:
  - "boxlang-1-18-0-released-every-cloud-every-node-every-agent"
  - "spring-boot-jpa-vs-jdbc"
  - "paging-dto-projections-spring-data-jpa"
  - "jpa-stock-race-spring-tests"
---

BxORM 2.0 runs on **Hibernate ORM 7.4**, and you can be productive with it in about five minutes. This is the first post in a five-part series for developers. Over the series we build one small app, an order system with customers, orders and items, and we use every important BxORM 2 feature along the way.

**The series**

1. **Your first entity** (this post): install, configure, save, load, update, delete and static helpers
2. **Modeling customers, orders and items**: properties, ids, timestamps, soft delete and relationships
3. **Querying without the pain**: HQL, criteria, paging, structs and streams
4. **Transactions, events and caching**: one connection, vetoable events and BoxCache
5. **Ship it**: errors, observability, the boot cache and cborm 6 for ColdBox apps

New to the release? Read the [BxORM 2.0 and cborm 6 announcement](https://www.ortussolutions.com/blog/boxlang-orm-20-and-cborm-6-hibernate-7-dynamically-supercharged) first, or just keep going. Everything here stands on its own.

## Install

Install the module and a JDBC driver. We use MySQL in this series, but any database Hibernate supports works.

```bash
box install bx-orm bx-mysql
```

## Configure the Application

Define a datasource and turn the ORM on in `Application.bx`:

```js
class {

    this.name = "shopfront";

    this.datasources = {
        appDB : {
            driver   : "mysql",
            host     : "localhost",
            port     : 3306,
            database : "shopfront",
            username : "root",
            password : ""
        }
    };
    this.datasource = "appDB";

    this.ormEnabled  = true;
    this.ormSettings = {
        // Where your entities live
        entityPaths   : [ "models" ],
        // Create and update tables from your entities (development only)
        dbcreate      : "update",
        // Fire entity events such as preInsert()
        eventHandling : true
    };
}
```

Three settings matter on day one:

- **`entityPaths`** tells BxORM where to look. Setting it avoids a startup scan of your whole app.
- **`dbcreate : "update"`** builds and updates tables from your entities. Great in development, never in production.
- **`eventHandling : true`** is required for any ORM event to fire. It is off by default.

Hibernate detects your database dialect automatically. Old Hibernate 5 dialect names still work if you have them in an existing config.

## Your First Entity

An entity is a class marked `@persistent`. Every property maps to a column. Create `models/Customer.bx`:

```js
@persistent
@table( "customers" )
@defaultSort( "name" )
class {

    @fieldtype( "id" )
    @generator( "native" )
    @ormtype( "integer" )
    property id;

    @ormtype( "string" )
    property name;

    @ormtype( "string" )
    @unique
    property email;

    @ormtype( "timestamp" )
    @autoTimestamp( "create" )
    property createdDate;

    function getDisplayName(){
        return getName() & " <" & getEmail() & ">"
    }
}
```

A few things to notice:

- `@generator( "native" )` lets the database pick the id strategy. That is an identity column on MySQL and a sequence on PostgreSQL and Oracle.
- `@autoTimestamp( "create" )` fills the property once, on insert. No event handler needed.
- `@defaultSort( "name" )` orders loads when the caller does not.
- Your own methods, like `getDisplayName()`, are just methods. They don't get in the way.

When the app starts, BxORM generates the Hibernate mapping and a Java facade class for the entity, and Hibernate maps it like a regular POJO. You never see any of it.

{{< gallery cols="1" >}}
entity-lifecycle.jpg | BxORM entity mapping at startup and persistence lifecycle | Diagram: classes mapped once at startup, then per request entityNew, entitySave, flush and commit, plus static shortcuts
{{< /gallery >}}

## Save

Create entities with `entityNew()` and save them with `entitySave()` inside a `transaction`. The insert is committed when the block ends:

```js
transaction {
    var ann = entityNew( "Customer", {
        name  : "Ann Lee",
        email : "ann@example.com"
    } )
    entitySave( ann )
}

println( ann.getId() ) // the id the database generated
```

`entitySave()` accepts an array too:

```js
transaction {
    entitySave( [ ann, bob, cy ] )
}
```

## Load

```js
// By primary key: null when there is no such row
var customer = entityLoadByPK( "Customer", 1 )

// By primary key, or throw an orm.notFound error
var customer = entityLoadByPKOrFail( "Customer", 1 )

// Several ids in one query: [ customer3, customer1, null ]
var customers = entityLoadByPK( "Customer", [ 3, 1, 99 ] )

// A filter, a sort and paging
var lees = entityLoad( "Customer", { name : "Ann Lee" }, "name asc", { maxResults : 10 } )
```

## Update

You don't need to call `entitySave()` to update. Loaded entities are tracked by Hibernate, which detects changes and updates the entity when the transaction commits. By default, Hibernate may include unchanged columns in the UPDATE statement. To update only modified columns, enable `@dynamicUpdate`.

You can also inspect pending changes before the transaction commits:

```js
transaction {
    var customer = entityLoadByPKOrFail( "Customer", 1 )
    customer.setEmail( "ann.lee@example.com" )

    entityIsDirty( customer )            // true
    entityGetDirtyProperties( customer ) // [ "email" ]
    ormIsSessionDirty()                  // true
} // UPDATE runs here
```

## Delete

```js
transaction {
    entityDelete( entityLoadByPK( "Customer", 1 ) )
}
```

In Part 2 we will turn this into a soft delete with a single annotation.

## Every Entity Is Its Own Repository

Here is the feature that makes day-to-day code shorter. At startup, every entity class gets **static methods**. Each one is the BIF you already know, with the entity name filled in. Import the class, then call them:

```js
import models.Customer

var customer = Customer::get( 1 )
var ann      = Customer::findWhere( { email : "ann@example.com" } )
var total    = Customer::count()
var page     = Customer::list( { max : 20, offset : 40, sort : "name" } )
```

The ones you will use most:

| Method | What it does |
| --- | --- |
| `get( id )` | The entity, or `null` |
| `getOrFail( id )` | The entity, or an `orm.notFound` error |
| `findWhere( filter )` | One match or `null`. Several matches raise `orm.query.nonUnique` |
| `findAllWhere( filter, sort )` | An array of matches |
| `first( filter, sort )` | The first match or `null` |
| `exists( idOrFilter )` | `true` or `false` |
| `count( filter )` | How many match |
| `list( options )` | Entities with `max`, `offset` and `sort` |
| `firstOrCreate( filter, properties )` | A match, or a new saved entity |
| `updateWhere( filter, values )` | One `UPDATE` statement, returns the row count |
| `deleteWhere( filter )` | One `DELETE` statement, returns the row count |
| `criteria()` | Start a criteria query (Part 3) |

Named arguments work too:

```js
Customer::findAllWhere( filter = { active : true }, sort = "name" )
```

A few real-world patterns:

```js
// Load or fail with a clear error
customer = Customer::getOrFail( rc.customerId )

// Find, or create on first use
transaction {
    tag = Tag::firstOrCreate( { name : rc.tag } )
}

// Bulk change in one statement
transaction {
    archived = Order::updateWhere( { status : "shipped" }, { status : "archived" } )
}
```

Two things to know about the bulk methods. `updateWhere()` and `deleteWhere()` fire no entity events and no cascades, and they refuse an empty filter, so you can't wipe a table by accident.

If you prefer the classic BIFs, nothing changes. Static methods are on by default, and you can turn them off with `staticMethods : false` in `ormSettings`.

## Try It in a Script

Put this in `app.bxs` next to your `Application.bx`:

```js
import models.Customer

transaction {
    Customer::firstOrCreate(
        { email : "ann@example.com" },
        { name : "Ann Lee" }
    )
}

println( "Customers: " & Customer::count() )
println( Customer::findWhere( { email : "ann@example.com" } ).getDisplayName() )
```

```bash
boxlang app.bxs
```

## Coming From BxORM 1.x or CFML?

Most of your existing ORM code can carry over. Familiar functions such as `entityNew()`, `entitySave()`, `entityLoad()` and `ormExecuteQuery()` remain available. However, BxORM 2.0 introduces some behavioral changes worth reviewing before upgrading. For example, entity event handling is disabled by default and must be explicitly enabled with `eventHandling : true`. Review the [upgrade guide](https://bxorm.ortusbooks.com/release-history/upgrading-to-2.0.0) before upgrading an existing application. Developers migrating from CFML should also consult the BxORM documentation for migration guidance.

## What's Next

You can now install BxORM, write an entity and do full CRUD with BIFs or static helpers. In **Part 2** we model the rest of the shop: orders, items, products and tags, with timestamps, soft delete, relationships and cascades.

- Docs: [Quick Start](https://bxorm.ortusbooks.com/getting-started/quick-start) and [Static Entity Methods](https://bxorm.ortusbooks.com/working-with-entities/static-methods)
- Course: [Learn BxORM](https://bxorm.boxlang.io/course/), lessons 1 to 5
- Website: [bxorm.boxlang.io](https://bxorm.boxlang.io)
