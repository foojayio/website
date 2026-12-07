---
title: "MongoDB Extension for Hibernate ORM Is Now GA: What Java Developers Should Know"
date: "2026-12-09"
description: "The MongoDB Extension for Hibernate ORM is now GA. See how JOIN support, optimistic locking, and HQL queries bring familiar Hibernate concepts to MongoDB."
authors: ["ricardo-mello"]
image: "hibernate-orm-ga-mongodb-cover.jpg"
categories: ["Databases", "Mongo", "Java Core", "Release Notes"]
related_posts:
  - "getting-started-with-hibernate-orm-and-mongodb"
  - "modeling-relationships-with-hibernate-orm-and-mongodb"
  - "from-spring-data-jpa-to-mongodb"
  - "batch-processing-mongodb-jakarta-ee-customer-segmentation"
---

MongoDB recently announced the General Availability (GA) of the MongoDB Extension for Hibernate ORM. In this article, we'll explore the key features Java developers should know about.

With this release, developers can take advantage of new capabilities such as JOIN support and optimistic locking, while continuing to use Hibernate features like Hibernate Query Language (HQL), making it even easier to work with MongoDB using familiar Hibernate concepts.

If you prefer a quick overview first, check out this [short video](https://www.youtube.com/shorts/EhfEjFj7pC4) where I walk through the highlights.

If you haven't read the first article in this series, I recommend checking it out here: [Getting Started With Hibernate ORM and MongoDB](https://foojay.io/today/getting-started-with-hibernate-orm-and-mongodb/). In that article, we introduced Hibernate ORM and demonstrated how to use it with MongoDB.

## Join Support

Let's start by exploring one of the exciting features introduced in the MongoDB Extension for Hibernate ORM GA release: support for joins.

As the name suggests, joins allow us to combine information from different entities based on their relationships.

Let's consider a simple example: an `Order` can contain multiple `OrderItem` entities. This is a classic one-to-many relationship.

In a relational database, we could retrieve orders and their associated items using a SQL query:

```sql
SELECT o.*, i.* FROM orders o JOIN items i ON o.id = i.orderId;
```

MongoDB also supports joining data across collections through the [$lookup](https://www.mongodb.com/docs/manual/reference/operator/aggregation/lookup/?utm_campaign=devrel&utm_source=third-party-content&utm_medium=cta&utm_content=hibernate-ga&utm_term=ricardo.mello) aggregation stage. We can achieve a similar result with the following pipeline:

```javascript
db.orders.aggregate([
  {
    $lookup: {
      from: "items",
      localField: "_id",
      foreignField: "orderId",
      as: "items"
    }
  },
  {
    $unwind: "$items"
  }
])
```

Here, `$lookup` matches documents from the `orders` and `items` collections, while `$unwind` creates a separate document for each matching item, giving us behavior similar to a SQL INNER JOIN.

**But what happens when we use Hibernate ORM with MongoDB?**

This is where things get interesting.

With the MongoDB Extension for Hibernate ORM, we don't need to write SQL or manually construct an aggregation pipeline. Instead, we can use the familiar Hibernate Query Language (HQL) or Jakarta Persistence Query Language (JPQL):

```java
session.createQuery("""
    select o from Order o join fetch o.items
    """, Order.class).getResultList();
```

Unlike the previous SQL and MongoDB examples, which return a separate result for each matching order item, this HQL query returns a list of `Order` entities. The `fetch` keyword instructs Hibernate to load the associated `OrderItem` entities as part of the same query, populating the `items` collection of each order.

For Hibernate to understand this association, we need to define the relationship between our entities.

For example, our `Order` and `OrderItem` entities are mapped as follows:

**Order.java**

```java
@Entity
@Table(name = "orders")
public class Order {

    @Id
    @ObjectIdGenerator
    private ObjectId id;

    private String customer;

    @OneToMany(mappedBy = "order")
    private List<OrderItem> items = new ArrayList<>();
}
```

**OrderItem.java**

```java
@Entity
@Table(name = "items")
public class OrderItem {

    @Id
    @ObjectIdGenerator
    private ObjectId id;

    private String product;

    @ManyToOne
    @JoinColumn(name = "orderId")
    private Order order;
}
```

With these annotations, Hibernate knows that one order can have multiple items, linked through the `orderId` field.

Behind the scenes, the MongoDB Extension for Hibernate ORM automatically translates the JOIN into a MongoDB aggregation pipeline using `$lookup` and `$unwind`.

This allows Java developers to work with familiar Hibernate concepts while MongoDB handles the underlying database operations.

## Optimistic Locking

Optimistic locking is a concurrency control technique that prevents two operations from accidentally overwriting each other's changes.

For example, imagine we have the following document representing an order in MongoDB:

```json
{
  "_id": ObjectId("6741f3a2c9e77a1b2c3d4e5f"),
  "customer": "Ricardo",
  "version": 0
}
```

Now, imagine two sessions accessing this document at the same time. Both can read and attempt to modify it. Although MongoDB guarantees atomicity at the document level, this doesn't prevent one session from overwriting changes made by another using outdated data.

**This is where optimistic locking comes in.**

With the MongoDB Extension for Hibernate ORM, we can enable this feature simply by adding the `@Version` annotation to our `Order` entity:

```java
@Version
private Long version;
```

With this annotation, Hibernate automatically manages the document's version.

For example, if two sessions load the same order at version 0, the first session can update it successfully, incrementing the version to 1.

When the second session attempts to update the same document, Hibernate checks whether the version is still 0. Since it has already changed, the update fails and Hibernate throws an `OptimisticLockException`. Behind the scenes, Hibernate includes the version in the MongoDB update and delete filters, ensuring that the operation only succeeds if the document is still at the expected version.

All of this without having to write the version check yourself.

## Querying MongoDB with Hibernate Query Language (HQL)

Another interesting capability of the MongoDB Extension for Hibernate ORM is the ability to query MongoDB using the familiar Hibernate Query Language (HQL).

Beyond retrieving complete entities, we can build queries to filter, sort, and return only the fields we need.

Let's consider an example where we want to retrieve the orders of a given customer, including the product of each item, sorted by product name. Using the same [HibernateUtil](https://github.com/mongodb-developer/mongodb-jvm-showcase/blob/main/java/hibernate/mongodb-hibernate-crud/src/main/java/com/mongodb/config/HibernateUtil.java) class from the first article to open a session, we can achieve this with the following HQL query:

```java
public List<OrderReturned> findByCustomer(String customer) {
    try (Session session = HibernateUtil.getSessionFactory().openSession()) {
        return session.createQuery("""
                select o.customer, item.product
                from Order o
                join o.items item
                where o.customer = :customer
                order by item.product asc
                """, OrderReturned.class)
                .setParameter("customer", customer)
                .getResultList();
    }
}
```

Here, we're combining several familiar HQL capabilities:

- **SELECT:** Retrieves only the fields we need instead of the entire entity.
- **WHERE:** Filters orders by customer using a query parameter.
- **ORDER BY:** Sorts the results by product name in ascending order.

Notice that we're also returning the results directly into an `OrderReturned` class rather than working with the complete `Order` entity.

For example, we can use a Java record:

```java
public record OrderReturned(
    String customer,
    String product
) {}
```

Behind the scenes, the MongoDB Extension for Hibernate ORM translates this query into a MongoDB aggregation pipeline, handling the filtering, sorting, and field selection automatically.

This allows us to write more complex queries using familiar Hibernate syntax without manually constructing MongoDB aggregation pipelines.

## What's next?

It's worth mentioning that while the MongoDB Extension for Hibernate ORM is now GA, the project continues to evolve, with new features and improvements on the way. So keep an eye out for future updates!

You can explore the complete source code in the [GitHub](https://github.com/mongodb-developer/mongodb-jvm-showcase/tree/main/java/hibernate/mongodb-hibernate-crud) repository, and for more details about supported features and capabilities, check out the [official documentation](https://www.mongodb.com/docs/languages/java/mongodb-hibernate/current/?utm_campaign=devrel&utm_source=third-party-content&utm_medium=cta&utm_content=hibernate-ga&utm_term=ricardo.mello).
