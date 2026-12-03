---
title: "From Spring Data JPA to MongoDB"
date: "2026-12-18"
description: "A beginner-friendly walkthrough of the MongoDB Extension for Hibernate ORM: build a Spring Boot app with H2, then move its persistence layer to MongoDB."
authors: ["rashmi-bhagwat"]
image: "spring-jpa-to-mongodb-cover.jpg"
categories: ["Spring", "Mongo", "Java Beginner", "Tutorials"]
related_posts:
  - "paging-dto-projections-spring-data-jpa"
  - "batch-processing-mongodb-jakarta-ee-customer-segmentation"
  - "build-your-first-saas-with-mongodb-ephemeral-clusters"
  - "how-i-built-an-ai-assistant-for-my-career-with-java-spring-ai-and-mongodb"
---

*A practical walkthrough: build a small Spring Boot app with H2, then explore what changes when Hibernate is backed by MongoDB.*

## The story: our database needs to change

Picture this: you've built a small customer service using Spring Boot. It can create a customer, list customers, find one by ID, and delete one. You used Spring Data JPA with an H2 database, so you didn't have to write SQL for every operation. Everything feels pleasantly straightforward.

Later, your team considers MongoDB. The first question is often, "Do we have to rewrite the whole application?" The honest answer is: not necessarily. The MongoDB extension for Hibernate ORM offers a way to keep using Hibernate's ORM model and Spring Data JPA repositories for supported operations, while storing data in MongoDB. It is not a drop-in switch for every relational feature, and a database migration still needs planning.

We'll build the H2 version first, then walk through the MongoDB version. The goal is to understand the moving parts, not to hide them behind magic.

## 1. Meet the tools

- **Spring Boot** helps us create and run a Java application with sensible defaults.
- **Spring Data JPA** provides repository interfaces such as `JpaRepository`, so common persistence operations need little boilerplate.
- **Hibernate ORM** is the ORM provider that maps Java objects to a persistence store. In the relational setup, it translates entity operations into SQL.
- **H2** is a small relational database that can run in memory, making it convenient for a first project.
- **MongoDB** stores BSON documents in collections rather than rows in relational tables.
- **MongoDB Extension for Hibernate ORM** connects Hibernate's ORM approach with MongoDB for the features supported by the extension.

## 2. What we are building

Our example is deliberately small: a `Customer` has an ID, name, email, and city. We'll expose six REST endpoints:

- `POST /customers` — create a customer
- `GET /customers` — list customers
- `GET /customers/{id}` — find a customer
- `PUT /customers/{id}` — update a customer
- `DELETE /customers/{id}` — delete a customer
- `GET /customers/city/{city}` — find customers in a city

In the first version, requests travel through a Spring Boot controller, a Spring Data JPA repository, and Hibernate to H2. In the second version, the web layer and most repository usage remain familiar, while the persistence configuration and database mapping are adapted for MongoDB.

## 3. Prepare your development environment

You'll need:

- Java 17 or later (install a JDK, for example [Eclipse Temurin](https://adoptium.net/))
- An IDE such as [IntelliJ IDEA](https://www.jetbrains.com/idea/download/)
- Maven (often bundled or managed by the IDE): https://maven.apache.org/download.cgi
- A browser and [Spring Initializr](https://start.spring.io/)
- For the MongoDB stage, a MongoDB deployment such as [MongoDB Atlas](https://www.mongodb.com/atlas/?utm_campaign=devrel&utm_source=third-party-content&utm_medium=cta&utm_content=buildrel-spring-jpa-mdb-foojay&utm_term=hugh.murray)

Spring Initializr generates the project skeleton. Maven downloads the dependencies listed in `pom.xml` from configured repositories, commonly Maven Central. You generally do not download each JAR manually.

## 4. Build the H2 version

### Create the project

{{< gallery cols="1" >}}
spring-initializr-project-setup.jpg | | Screenshot of the Spring Initializr website with Project set to Maven, Language Java, Spring Boot 4.0.0, Group com.example, Artifact customer-app, Packaging Jar, and Java 17 selected, with no dependencies added yet.
{{< /gallery >}}

Select the following options in Spring Initializr:

- Project: Maven
- Language: Java
- Spring Boot: Choose a compatible stable version (4.0.0 is shown here).
- Group: `com.example`
- Artifact: `customer-app`
- Name: `customer-app`
- Packaging: Jar
- Java: 17 or later

Under Dependencies, click Add Dependencies and select:

- **Spring Web** – To build REST APIs and handle HTTP requests.
- **Spring Data JPA** – To simplify database operations using JPA.
- **H2 Database** – To use an in-memory database during development and testing.

Once you have selected all the options and dependencies:

1. Click Generate to download the project as a ZIP file.
2. Extract the downloaded ZIP file.
3. Open the extracted project in your preferred IDE, such as IntelliJ IDEA, Eclipse, or VS Code.
4. Allow Maven to download the required dependencies and complete the project setup.

### Dependencies

The important dependencies in the initial `pom.xml` are:

```xml
<dependencies>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-data-jpa</artifactId>
    </dependency>
    <dependency>
        <groupId>com.h2database</groupId>
        <artifactId>h2</artifactId>
        <scope>runtime</scope>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-test</artifactId>
        <scope>test</scope>
    </dependency>
</dependencies>
```

Let the Spring Boot parent manage compatible dependency versions rather than pinning each library independently. Keep the Spring Boot parent and `spring-boot-maven-plugin` generated by Initializr.

Open `src/main/resources/application.properties` in your Spring Boot project. Add the following H2 settings to that file (create `application.properties` if it does not already exist):

```properties
spring.application.name=customer-app
spring.datasource.url=jdbc:h2:mem:customerdb
spring.datasource.driver-class-name=org.h2.Driver
spring.datasource.username=sa
spring.datasource.password=
spring.jpa.hibernate.ddl-auto=update
spring.jpa.show-sql=true
spring.h2.console.enabled=true
spring.h2.console.path=/h2-console
```

This configuration uses an in-memory database, so its data is cleared when the application stops. After starting the application, open the H2 console at `http://localhost:8080/h2-console`. On the login page, set JDBC URL to `jdbc:h2:mem:customerdb`, User Name to `sa`, and leave Password blank.

### Create the entity

Create a package called `entity`, and create a `Customer` entity class.

**Customer.java**

```java
package com.example.customerapp.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

@Entity
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;
    private String email;
    private String city;

    public Customer() {
    }

    public Customer(String name, String email, String city) {
        this.name = name;
        this.email = email;
        this.city = city;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }
}
```

For the relational version, `@Entity` tells Hibernate to persist this class, `@Id` marks its primary key, and `@GeneratedValue` asks the configured relational database strategy to generate the ID. Hibernate creates a table representation for the entity.

### Create the repository

**CustomerRepository.java**

```java
package com.example.customerapp.repository;

import com.example.customerapp.entity.Customer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CustomerRepository extends JpaRepository<Customer, Long> {
    // Find customers by city
    List<Customer> findByCity(String city);
}
```

The interface is small on purpose. `JpaRepository` provides common methods such as `save`, `findAll`, `findById` and `deleteById`. Spring Data creates the implementation when the application starts. I have added one custom example if you need to add a new method in the implementation apart from the default ones.

### Create the controller

```java
package com.example.customerapp.controller;

import com.example.customerapp.entity.Customer;
import com.example.customerapp.repository.CustomerRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/customers")
public class CustomerController {

    private final CustomerRepository repository;

    public CustomerController(CustomerRepository repository) {
        this.repository = repository;
    }

    // Create a customer (any ID sent by the client is ignored, so POST always inserts a new customer)
    @PostMapping
    public Customer create(@RequestBody Customer customer) {
        customer.setId(null);
        return repository.save(customer);
    }

    // Get all customers
    @GetMapping
    public List<Customer> getAll() {
        return repository.findAll();
    }

    // Find customer by ID
    @GetMapping("/{id}")
    public Customer getById(@PathVariable Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found"));
    }

    // Update a customer
    @PutMapping("/{id}")
    public Customer update(@PathVariable Long id, @RequestBody Customer updated) {
        Customer customer = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found"));
        customer.setName(updated.getName());
        customer.setEmail(updated.getEmail());
        customer.setCity(updated.getCity());
        return repository.save(customer);
    }

    // Delete customer by ID
    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        repository.deleteById(id);
    }

    // Find customers by city
    @GetMapping("/city/{city}")
    public List<Customer> getByCity(@PathVariable String city) {
        return repository.findByCity(city);
    }
}
```

### Run and test it

From the project directory, run:

```bash
mvn spring-boot:run
```

Once the app is running, try these requests in Postman, an IDE HTTP client, or curl:

Create a customer:

```
POST http://localhost:8080/customers
Content-Type: application/json

{ "name": "John", "email": "john@example.com", "city": "London" }
```

List customers: `GET http://localhost:8080/customers`

Find by ID: `GET http://localhost:8080/customers/{id}`, where `{id}` is the ID from the POST response.

Delete by ID: `DELETE http://localhost:8080/customers/{id}`, where `{id}` is the ID from the POST response.

If the POST request succeeds, the response should include a generated ID. You now have a working baseline to compare against.

## 5. Move the persistence layer to MongoDB

If you are new to MongoDB clusters, see the [guide on setting up MongoDB clusters](https://www.mongodb.com/docs/get-started/?utm_campaign=devrel&utm_source=third-party-content&utm_medium=cta&utm_content=buildrel-spring-jpa-mdb-foojay&utm_term=hugh.murray#std-label-unified-get-started).

Next, create a MongoDB deployment. MongoDB Atlas is a convenient option for a tutorial: create an account, create a cluster, add a database user, allow your development IP in Network Access, and copy the Java connection string from the Connect menu. Replace its placeholders with your credentials. Do not commit a real password or connection string to source control.

The connection string is similar to:

```
mongodb+srv://<username>:<password>@<cluster-host>/customerdb?retryWrites=true&w=majority
```

For exact dependency versions and setup, follow MongoDB's current getting-started guide. The newly introduced starter is documented as `org.mongodb:mongodb-hibernate-spring-boot-starter`. The MongoDB Hibernate extension is evolving, so confirm the current Spring Boot, Hibernate ORM, and extension compatibility before copying version numbers into a project.

### Update Maven dependencies

```xml
<parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>4.1.x</version>
    <relativePath/>
</parent>

<properties>
    <java.version>17</java.version>
    <hibernate.version>7.4.7.Final</hibernate.version>
</properties>

<dependencies>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-data-jpa</artifactId>
    </dependency>
    <dependency>
        <groupId>org.mongodb</groupId>
        <artifactId>mongodb-hibernate-spring-boot-starter</artifactId>
        <version>1.0.0</version>
    </dependency>
</dependencies>
```

Remove the H2 dependency from this version. Use the Spring Boot and Hibernate versions specified as compatible in the current MongoDB starter documentation; do not assume that every Spring Boot project can simply add this starter unchanged.

### Configure the MongoDB connection

```properties
spring.application.name=customer-app
spring.jpa.database-platform=MongoDB
spring.mongodb.uri=${MONGODB_URI}
spring.jpa.properties.com.mongodb.hibernate.semantics.nulls=MQL
```

Set `MONGODB_URI` as an environment variable to the connection string supplied by MongoDB Atlas. For example, in a macOS or Linux shell:

```bash
export MONGODB_URI='mongodb+srv://<username>:<password>@<cluster-host>/customerdb?retryWrites=true&w=majority'
```

In PowerShell:

```powershell
$env:MONGODB_URI="mongodb+srv://<username>:<password>@<cluster-host>/customerdb?retryWrites=true&w=majority"
```

The starter documentation describes the MongoDB platform setting and null semantics configuration. Follow the current official guide for any additional properties required by the version you use.

### Adapt the entity ID

The main difference is the ID-generation strategy. The repository operations and controller structure remain almost identical.

**Approach 1: Long ID with SEQUENCE generation (recommended for a smaller migration)**

**Customer.java**

```java
package com.example.customerapp.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;

@Entity
public class Customer {

    @Id
    @GeneratedValue(
            strategy = GenerationType.SEQUENCE,
            generator = "customer_SEQ"
    )
    @SequenceGenerator(
            name = "customer_SEQ",
            sequenceName = "customer_SEQ",
            allocationSize = 50
    )
    private Long id;

    private String name;
    private String email;
    private String city;

    public Customer() {
    }

    public Customer(String name, String email, String city) {
        this.name = name;
        this.email = email;
        this.city = city;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }
}
```

**CustomerRepository.java**

```java
package com.example.customerapp.repository;

import com.example.customerapp.entity.Customer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CustomerRepository extends JpaRepository<Customer, Long> {
    // Find customers by city
    List<Customer> findByCity(String city);
}
```

The repository inherits the default CRUD methods from `JpaRepository`, and keeps the same `findByCity` derived query as the H2 version.

**CustomerController.java**

```java
package com.example.customerapp.controller;

import com.example.customerapp.entity.Customer;
import com.example.customerapp.repository.CustomerRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/customers")
public class CustomerController {

    private final CustomerRepository repository;

    public CustomerController(CustomerRepository repository) {
        this.repository = repository;
    }

    // Create a customer (any ID sent by the client is ignored, so POST always inserts a new customer)
    @PostMapping
    public Customer create(@RequestBody Customer customer) {
        customer.setId(null);
        return repository.save(customer);
    }

    // Get all customers
    @GetMapping
    public List<Customer> getAll() {
        return repository.findAll();
    }

    // Find customer by ID
    @GetMapping("/{id}")
    public Customer getById(@PathVariable Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found"));
    }

    // Delete customer by ID
    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        repository.deleteById(id);
    }

    // Update a customer
    @PutMapping("/{id}")
    public Customer update(@PathVariable Long id, @RequestBody Customer updated) {
        Customer customer = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found"));
        customer.setName(updated.getName());
        customer.setEmail(updated.getEmail());
        customer.setCity(updated.getCity());
        return repository.save(customer);
    }

    // Find customers by city
    @GetMapping("/city/{city}")
    public List<Customer> getByCity(@PathVariable String city) {
        return repository.findByCity(city);
    }
}
```

How ID generation works: Hibernate uses sequence-style generation through the MongoDB extension. The sequence counter is maintained in MongoDB, so no manual ID generation is required in the controller.

**Initialize the sequence counter.** The configuration above leaves schema management off (the default for MongoDB-backed persistence units is `none`), so on a fresh database the `customer_SEQ` counter does not exist yet and the first `POST` cannot allocate an ID. Choose one of these:

- **Let the extension create it.** Enable schema management with the Jakarta Persistence property documented by MongoDB, for example by adding this line to `application.properties`:

  ```properties
  spring.jpa.properties.jakarta.persistence.schema-generation.database.action=create
  ```

- **Create it yourself.** Insert one document into the `hibernate_sequences` collection. `_id` must match the generator's `sequenceName`, `next_value` must match its `initialValue` (default `1`), and `increment` must match its `allocationSize` (`50` here). Both numeric fields must be 64-bit integers (BSON `Int64`), otherwise the application fails to start:

  ```javascript
  db.hibernate_sequences.insertOne({
      _id: "customer_SEQ",
      next_value: Long(1),
      increment: Long(50)
  });
  ```

The UUID approach below needs no counter, so you can skip this step if you use it.

**Approach 2: String ID with UUID generation (alternative for distributed applications)**

**Customer.java**

```java
package com.example.customerapp.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

@Entity
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    private String name;
    private String email;
    private String city;

    public Customer() {
    }

    public Customer(String name, String email, String city) {
        this.name = name;
        this.email = email;
        this.city = city;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }
}
```

**CustomerRepository.java**

```java
package com.example.customerapp.repository;

import com.example.customerapp.entity.Customer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CustomerRepository extends JpaRepository<Customer, String> {
    // Find customers by city
    List<Customer> findByCity(String city);
}
```

**CustomerController.java**

```java
package com.example.customerapp.controller;

import com.example.customerapp.entity.Customer;
import com.example.customerapp.repository.CustomerRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/customers")
public class CustomerController {

    private final CustomerRepository repository;

    public CustomerController(CustomerRepository repository) {
        this.repository = repository;
    }

    // Create a customer (any ID sent by the client is ignored, so POST always inserts a new customer)
    @PostMapping
    public Customer create(@RequestBody Customer customer) {
        customer.setId(null);
        return repository.save(customer);
    }

    // Get all customers
    @GetMapping
    public List<Customer> getAll() {
        return repository.findAll();
    }

    // Find customer by ID
    @GetMapping("/{id}")
    public Customer getById(@PathVariable String id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found"));
    }

    // Delete customer by ID
    @DeleteMapping("/{id}")
    public void delete(@PathVariable String id) {
        repository.deleteById(id);
    }

    // Update a customer
    @PutMapping("/{id}")
    public Customer update(@PathVariable String id, @RequestBody Customer updated) {
        Customer customer = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found"));
        customer.setName(updated.getName());
        customer.setEmail(updated.getEmail());
        customer.setCity(updated.getCity());
        return repository.save(customer);
    }

    // Find customers by city
    @GetMapping("/city/{city}")
    public List<Customer> getByCity(@PathVariable String city) {
        return repository.findByCity(city);
    }
}
```

How ID generation works: Hibernate generates a UUID when the entity is persisted. The ID is stored as a string, and no MongoDB sequence counter is needed.

### Run the MongoDB version

After reloading Maven, setting `MONGODB_URI`, and confirming MongoDB Atlas network access, run the application again:

```bash
mvn spring-boot:run
```

Try the same REST endpoints, substituting the ID returned by the `POST` response in the ID-based requests. With the `Long` approach this is a number; with the UUID approach it is a UUID string, so `/customers/1` will not match. Then inspect your MongoDB Atlas database and confirm that a customer document has been stored. The actual collection name and document field mapping depend on the extension's naming and mapping rules.

In the example:

- Database: `customerdb`
- Collection: `customers`
- Document: one customer record
- Identifier (approach 1, `Long` with `SEQUENCE`): `_id` stored as a BSON 64-bit integer (`Int64`)
- Identifier (approach 2, `String` with `UUID`): `_id` stored as a BSON string

### What's happening behind the scenes?

We've now run the same application against two different databases, using the same familiar Spring Data JPA repository methods. But while our Java code looks largely unchanged, the way our data is persisted is quite different.

Consider the following repository operation:

```java
repository.save(customer);
```

When we were using H2, Spring Data JPA delegated the operation to Hibernate ORM, which generated SQL to persist our customer in a relational table. For a new customer, the resulting SQL would resemble:

```sql
INSERT INTO customer (name, email, city)
VALUES ('John', 'john@example.com', 'London');
```

With MongoDB, Hibernate still manages the persistence operation, but the MongoDB Extension for Hibernate ORM translates it into operations supported by MongoDB rather than relational SQL.

Conceptually, inserting our customer resembles:

```javascript
db.Customer.insertOne({
    _id: "generated-uuid",
    name: "John",
    email: "john@example.com",
    city: "London"
});
```

These examples illustrate the different persistence models rather than the exact statements generated by Hibernate. The actual MongoDB collection name and BSON representation depend on the extension's mapping configuration.

The important distinction is that our application continues interacting with Hibernate through the same persistence APIs, while the extension handles communication with MongoDB.

This also applies to supported repository queries. Methods such as `findById()` and `findAll()` continue to provide familiar Java interfaces, even though the underlying database operations have changed.

This is the main benefit of the extension: developers can retain much of their existing Hibernate knowledge and application structure without having to rewrite every persistence operation using MongoDB-specific APIs.

## 6. What changed and what stayed familiar?

| Area | H2 version | MongoDB version |
| --- | --- | --- |
| Database | H2 relational database | MongoDB document database |
| Persistence API | Spring Data JPA | Spring Data JPA, where supported |
| ORM | Hibernate ORM | Hibernate ORM + MongoDB extension |
| Repository | `JpaRepository<Customer, Long>` | `JpaRepository<Customer, String>` in this example |
| Entity annotations | `@Entity`, `@Id` | `@Entity`, `@Id`, with adapted ID mapping |
| Connection | JDBC URL and H2 driver | MongoDB URI and extension starter |
| Data shape | Table rows and columns | Documents in collections |
| Migration of existing data | Not applicable in initial build | Separate export/transform/import task |

The real achievement is that we brought MongoDB into our application with surprisingly few changes to the existing code. By leveraging the MongoDB extension for Hibernate ORM, we retained much of our familiar Spring Boot and Spring Data JPA approach while unlocking MongoDB's document-based storage, making the transition feel less like a rewrite and more like a natural evolution of our application.

## 7. A few important cautions

- **Data migration**: Adding the MongoDB dependency does not transfer existing H2 records. Export and import existing data separately, ensuring IDs and field types are mapped correctly. For this tutorial, a fresh MongoDB database is used. See MongoDB's guide on creating entities to represent collections.
- **Feature compatibility**: Not all JPA and Hibernate features behave identically with MongoDB. Check support for relationships, queries, locking, and transactions in the MongoDB – Hibernate ORM feature compatibility documentation.
- **Relationship modelling**: MongoDB supports embedded documents and references. Choose between them based on how related data is accessed and updated. See MongoDB's data modelling, entity creation, and feature compatibility documentation.
- **Integration testing**: H2 tests do not guarantee MongoDB compatibility. Test CRUD operations, custom queries, and ID generation against MongoDB. Use `@SpringBootTest` for integration testing with the MongoDB starter, following MongoDB's Spring Boot and Spring Data JPA integration guide.
- **Version compatibility**: Verify the Spring Boot, Hibernate ORM, and MongoDB extension versions before upgrading or configuring dependencies. Refer to the MongoDB Spring Boot starter guide and its compatibility documentation.

Remember: switching the database dependency is only one part of migration. Data conversion, MongoDB-specific modelling, and integration testing are equally important.

## 8. Is this the right approach for your project?

The extension is worth exploring when your team already knows Hibernate and wants to reuse supported JPA patterns while adopting MongoDB. It can reduce the amount of application code that needs to change.

If your application depends heavily on SQL joins, relational constraints, stored procedures or database-specific SQL, moving to MongoDB may involve a substantial redesign. And if you are building a MongoDB-first application, Spring Data MongoDB or the MongoDB Java driver may be a more direct fit.

Choose the persistence approach based on your data model and application needs, not just on how similar the repository code looks.

## Conclusion

We began with a tiny customer app: a JPA entity, a repository, and a REST controller backed by H2. Then we explored how the MongoDB Extension for Hibernate ORM enables a Spring Data JPA-style application to persist data in MongoDB for supported features.

The practical lesson is simple: the controller and repository can remain familiar, but the database configuration, ID mapping, query behavior, and data migration still matter. The extension gives Hibernate developers another path to MongoDB; it does not turn a document database into a relational one or make every migration effortless.

If you are learning this for the first time, build the H2 version, make a few API calls, then work through the MongoDB changes slowly. Seeing both versions side by side is often much clearer than starting with the extension alone.

Ready to explore the benefits of MongoDB Atlas? [Get started now](https://www.mongodb.com/atlas/?utm_campaign=devrel&utm_source=third-party-content&utm_medium=cta&utm_content=buildrel-spring-jpa-mdb-foojay&utm_term=hugh.murray).

Any questions? Come chat with us in the [MongoDB Community Forum](https://www.mongodb.com/community/forums/?utm_campaign=devrel&utm_source=third-party-content&utm_medium=cta&utm_content=buildrel-spring-jpa-mdb-foojay&utm_term=hugh.murray).

**Official references**:

- [MongoDB — Get started with the Hibernate ORM extension](https://www.mongodb.com/docs/languages/java/mongodb-hibernate/upcoming/get-started/?utm_campaign=devrel&utm_source=third-party-content&utm_medium=cta&utm_content=buildrel-spring-jpa-mdb-foojay&utm_term=hugh)
- [MongoDB — Spring Boot starter guide](https://www.mongodb.com/docs/languages/java/mongodb-hibernate/upcoming/spring-boot/get-started/?utm_campaign=devrel&utm_source=third-party-content&utm_medium=cta&utm_content=buildrel-spring-jpa-mdb-foojay&utm_term=hugh)
- [MongoDB — Spring Boot integration](https://www.mongodb.com/docs/languages/java/mongodb-hibernate/upcoming/spring-boot/?utm_campaign=devrel&utm_source=third-party-content&utm_medium=cta&utm_content=buildrel-spring-jpa-mdb-foojay&utm_term=hugh)
- [MongoDB — Feature compatibility](https://www.mongodb.com/docs/languages/java/mongodb-hibernate/upcoming/feature-compatibility?utm_campaign=devrel&utm_source=third-party-content&utm_medium=cta&utm_content=buildrel-spring-jpa-mdb-foojay&utm_term=hugh)
- [Spring Initializr](https://start.spring.io/)
- [MongoDB Atlas](https://www.mongodb.com/atlas/?utm_campaign=devrel&utm_source=third-party-content&utm_medium=cta&utm_content=buildrel-spring-jpa-mdb-foojay&utm_term=hugh)
