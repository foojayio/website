---
title: "Harmonia: Bringing Real Components to Server-Side Templating"
date: "2026-12-29"
description: "Harmonia is an open-source Java template engine with typed components, slots and build-time checking, using a Thymeleaf-like syntax."
authors:
  - "marccollin"
image: "preview.jpg"
categories:
  - "Java Core"
  - "Library"
  - "Developer Tools"
  - "Thymeleaf"
related_posts:
  - "server-side-ui-components-with-shadleaf"
  - "spring-boot-java-template-engine-jte"
  - "server-side-rendering-with-spring-boot"
  - "augmenting-the-client-with-htmx"
---

Thymeleaf fragments are not components. They can take named parameters and accept caller-provided markup, but those are conventions, not contracts: parameters are untyped, nothing says which ones are required, and nothing is verified before runtime.

[Harmonia](https://github.com/marccollin/harmonia/tree/v0.5.0) is an open-source, component-based HTML template engine for Java. You declare a component's contract in Java with two annotations, `@Component` and `@Parameter`, write its HTML template, and the build checks every use of it. The syntax is deliberately close to Thymeleaf, and the runtime is framework-neutral, with adapters for Spring Boot, Quarkus and Micronaut (Spring Boot is the most thoroughly tested so far).

In this article I explain what Harmonia is, where the idea comes from, how the two annotations work, and how it compares to what the Java ecosystem already offers.

## Harmonia in 60 seconds

A component is a Java type plus an HTML template. Here is the Java side:

```java
import dev.harmonia.api.Component;
import dev.harmonia.api.Parameter;

@Component(name = "product-card", template = "components/product-card.html")
public record ProductCard(@Parameter Product product) {
}
```

And the template, `components/product-card.html`:

```html
<article class="product-card">
  <h3 comp:text="${product.name}">Product</h3>
  <p comp:text="${product.description}">Description</p>
  <strong comp:text="${product.price}">0 EUR</strong>
</article>
```

Any other template can now use it as a custom tag:

```html
<comp:product-card product="${product}"></comp:product-card>
```

Now the part that matters. Because `product` is declared as a `Product`, the build can verify `${product.name}` and reject a typo like `${product.name2}`. It also rejects calls to unknown components, unknown parameters and missing required ones. Nothing has to run to find these mistakes.

## A brief history of Java server-side UI

Java has been generating HTML on the server for a very long time, and each generation of tools solved a different problem.

- **JSP** put Java into HTML pages and later added tag libraries. It answered "how do I render data as a page", but scriptlets made reuse awkward and logic leaked into views.
- **Velocity and FreeMarker** moved Java out of the page. They gave designers a small template language and a clear separation between model and view. They render data well, but a template is still a text file with includes and macros.
- **Thymeleaf** introduced "natural templates": the file is valid HTML that opens in a browser, and the logic lives in attributes. Fragments and layouts improved reuse, but a fragment is still just a piece of a template.
- **GWT** took a different road: write the UI in Java and compile it to JavaScript. It brought real widgets, but the UI moved to the client, and the toolchain with it.
- **Tapestry and Wicket** brought real component models to the server. Wicket builds a tree of Java objects that mirrors the HTML, with state and a lifecycle. Tapestry provides managed pages and components with their own lifecycle and events. They are the closest thing to what Angular and React later brought to the frontend, but the price is tight coupling between templates and Java code, and a model that is heavy for a team that just wants to render a page.

Most teams end up between two extremes: simple template engines that render data well but have no component model, and component frameworks that ask you to adopt a whole object model.

## The gap: fragments are not components

A button, a table or a dialog is a template fragment that every page includes. Thymeleaf fragments can take named parameters and accept caller-provided markup, but the contract is informal: parameters have no declared types, required inputs are not enforced, and extension points are not declared, so nothing tells the build when a caller gets it wrong.

Meanwhile Angular and React turned the component model into the default mental model for frontend developers. Server-side engines have not offered a lightweight equivalent. That gap is why many Spring Boot teams end up adding React or Angular, not because they need client-side state, but because they want components. [Shadleaf](https://foojay.io/today/server-side-ui-components-with-shadleaf/) is a good recent example of the same frustration, tackled with a component library on top of Thymeleaf.

## Where the inspiration comes from

Harmonia takes its vocabulary from the way Angular and React encourage developers to build interfaces: small, reusable pieces with explicit inputs, composed into larger views.

| Frontend concept | Harmonia counterpart |
| --- | --- |
| Angular `@Input()` / React props | `@Parameter` |
| Angular content projection / React `children` | Slots and fills |
| Component selector / JSX tag | `<comp:product-card>` |
| TypeScript checking of props | Build-time validation of expressions and calls |

These are design influences, not API compatibility. The important idea is a **component boundary**, not just a reusable piece of markup. A component declares what data it accepts and where callers may supply content. Callers don't need to know its internal HTML, so the template can evolve without touching every page that uses it.

### And a nod to Tapestry and Wicket

The Java world did not wait for React to discover components. Tapestry and Wicket made components central to server-side web development years earlier, and Harmonia owes them the idea that a page should be a composition of named, reusable pieces rather than one big template.

Where Harmonia departs is in how much machinery a component carries:

| | Wicket | Tapestry | Harmonia |
| --- | --- | --- | --- |
| What a component is | A server-side Java object in a component hierarchy | A managed page or component class with a framework lifecycle | A contract (Java type) plus an HTML template |
| State and events | Held in the component tree | Framework event handling | Owned by controllers and services |
| Coupling to Java code | Tight: markup mirrors the object tree | Annotated classes tied to templates | Light: parameters in, HTML out |

In short, Harmonia keeps the composition idea and drops the application-level component machinery. A component is a rendering contract, not a framework-managed UI object.

What Harmonia deliberately does *not* borrow is the client side. There is no virtual DOM, no client-side lifecycle, no hydration and no reactive updates. Rendering stays on the server, and browser behavior remains ordinary HTML plus whatever JavaScript you choose to add.

## `@Component`: naming the contract

`@Component` turns a Java type into a component. It has two attributes:

- `name`: the tag name callers use. `name = "product-card"` becomes `<comp:product-card>`.
- `template`: the path of the HTML template that renders it.

The annotated type can be a record, as above, or a plain class. It is a **contract**, not a runtime object: Harmonia never instantiates it to render the component. This is the key difference from Wicket. There is no component tree to build, no state to keep, and no event handlers to wire. Controllers and services keep owning requests, business logic and state.

The annotation processor reads these declarations at compile time and generates direct accessors for the model types reachable from the parameters. Expressions such as `${customers[0].address.street}` therefore read your domain objects without reflection, which also helps with native image builds.

## `@Parameter`: typed inputs

`@Parameter` declares one input of the component. Its Java type is the type the build uses to check the template. If the parameter is a `Product`, then `${product.name}` is proven at build time, and `${product.name2}` fails with an `UNKNOWN_MEMBER` error that points to the exact location in the template.

Parameters can be required or optional, with a default:

```java
@Component(name = "customer-card", template = "components/customer-card.html")
public final class CustomerCard {
  @Parameter(name = "customer") Customer customer;
  @Parameter(name = "title", required = false, hasDefault = true, defaultValue = "Customer") String title;
}
```

Callers then supply them as attributes:

```html
<comp:customer-card customer="${customer}" title="Account">
</comp:customer-card>
```

Omit `customer` and the build fails. Pass a parameter that doesn't exist and the build fails. The component's contract is no longer a convention you have to remember: it is code that the compiler and the template validator both read.

## Slots and fills: content from the caller

Parameters carry data. **Slots** let the caller inject content. A component declares an insertion point with `<comp:slot>`:

```html
<section class="panel">
  <h2 comp:text="${title}">Panel title</h2>
  <div class="panel-body">
    <comp:slot name="default">
      <p>No content supplied.</p>
    </comp:slot>
  </div>
  <footer>
    <comp:slot name="actions">
      <span>No actions available.</span>
    </comp:slot>
  </footer>
</section>
```

The caller fills them:

```html
<comp:content-panel title="Account">
  <p>Your account details go here.</p>
  <comp:fill slot="actions">
    <a href="/account/edit">Edit account</a>
  </comp:fill>
</comp:content-panel>
```

Ordinary children fill the `default` slot. A named `comp:fill` replaces the fallback content of its slot. Slots are optional by default, and `required="true"` makes a fill mandatory. A slot can even be forwarded to a child component, so layered components such as a card inside a page shell compose naturally.

The build rejects unknown slots, duplicate fills, missing required slots and call cycles between components.

## Typed pages with `@TemplateEntryPoint`

Components get their types from `@Parameter`. For a complete page, you declare the root model with `@TemplateEntryPoint`:

```java
@TemplateEntryPoint(template = "views/catalog.html")
public record CatalogView(List<Product> products) {
    public record Product(String name, boolean available) {
    }
}
```

```html
<ul>
  <li comp:each="product : ${products}" comp:if="${product.available}">
    <span comp:text="${product.name}">Product name</span>
  </li>
</ul>
```

Validation understands the collection element type, the iteration scope and the model properties. Harmonia is also honest about its limits: when static information is insufficient (an `Object`, a raw `Map`), the expression is reported as **dynamic** instead of being presented as safe. Untyped pages and dynamic models remain supported.

## Pages and fragments from the same template

Because a component is a contract plus a template, you can render it inside a full page or on its own:

```java
engine.renderComponent("customer-card", parameters, slots, context, output);
```

That makes HTMX-style partial updates straightforward: return just the component that changed, without keeping a second version of the markup for the fragment case. You keep HTMX, your server and your template engine, but with real components.

## Compiled or interpreted

Harmonia can render a template in two ways, and you can choose.

- **Compiled (the default).** At build time the Gradle or Maven plugin generates one Java class per template. At runtime the engine runs that class instead of walking the template. Nothing changes in your templates or your application.
- **Interpreted.** The engine walks the parsed template with an interpreter. Start the JVM with `-Dharmonia.compiled=false` to use it everywhere, or pass the mode to the constructor when you need both in the same JVM, for example in tests or benchmarks.

The output is byte-for-byte identical in both modes; only the speed changes. The engine also falls back to the interpreter on its own, template by template: when no generated class exists (a template added after the build), when the template no longer matches its generated class, or when a renderer is too large to compile. In development, an edited template is simply interpreted until the next build.

A few things, such as method calls, `@{...}` URLs and `#{...}` messages, are handed back to the interpreter one expression at a time, so the behavior and error messages stay the same.

This gives you the best of both worlds: the speed of precompiled templates in production, and a forgiving interpreter during development and as a safety net.

## Familiar to Thymeleaf users

The syntax uses attribute directives and delimited expressions, so a Thymeleaf developer can read it immediately:

| Intent | Harmonia |
| --- | --- |
| Escaped text | `comp:text="${name}"` |
| Condition | `comp:if="${enabled}"` / `comp:unless="${enabled}"` |
| Loop | `comp:each="item,state : ${items}"` |
| Dynamic attribute | `comp:attr-title="${title}"` |
| Conditional CSS class | `comp:class-active="${active}"` |
| Localized message | `comp:text="#{welcome}"` |

The syntax is familiar, but Harmonia is **not Thymeleaf-compatible**. It has its own expression grammar and component model, not Thymeleaf dialects or Spring EL. Migration requires work and verification, and the repository includes a [Thymeleaf migration guide](https://github.com/marccollin/harmonia/blob/v0.5.0/docs/thymeleaf-migration.md). Text and attribute values are escaped for their output context.

## Harmonia and jte: different bets

[jte](https://jte.gg/) is known for speed. Its templates are compiled to Java classes during the build, which keeps runtime overhead very low. Harmonia's compiled mode follows a similar idea. The repository includes a benchmark module comparing Harmonia, Thymeleaf and jte through real Spring MVC requests, and in the author's runs on a developer machine (200 table rows, JDK 27) the result was roughly 16,800 requests per second for compiled Harmonia and 11,000 for interpreted Harmonia, against about 20,300 for jte and 2,000 for Thymeleaf. Treat these numbers as indicative only: they depend on the template, the JVM and the hardware, so measure with your own pages.

But raw render throughput is not the question Harmonia asks. Its bet is that the bottleneck in many codebases is the cost of **unverified fragments**: runtime surprises, duplicated template logic, and the inability to safely reuse a component across pages because nothing guarantees its contract.

If jte's question is "how fast can we render?", Harmonia's question is "how do we make components safe to reuse?". They are different concerns, and a design system is where Harmonia's contracts pay off most.

## Try it

Harmonia is published on Maven Central under `io.github.marccollin`. With Gradle and Spring Boot:

```kotlin
plugins {
    java
    id("io.github.marccollin.harmonia") version "0.5.0"
}

dependencies {
    implementation(platform("io.github.marccollin:harmonia-bom:0.5.0"))
    annotationProcessor(platform("io.github.marccollin:harmonia-bom:0.5.0"))
    implementation("io.github.marccollin:harmonia-api")
    implementation("io.github.marccollin:harmonia-spring-boot-starter")
    annotationProcessor("io.github.marccollin:harmonia-processor")
}
```

The annotation processor discovers your components, the Gradle plugin parses and validates the templates, and at runtime the engine renders them. Maven is supported too. For other frameworks, use `harmonia-quarkus-runtime` for Quarkus or `harmonia-micronaut` for Micronaut instead of the Spring Boot starter, and the repository has a sample for each (`:samples:quarkus:run` and `:samples:micronaut:run`). To see a working example, clone the repository and run the Spring Boot component-store sample:

```bash
./gradlew -PwithThim=false :samples:spring-components:run
```

Then open `http://localhost:8080/`. The [getting started guide](https://github.com/marccollin/harmonia/blob/v0.5.0/docs/getting-started.md) walks from an empty Spring Boot project to a rendered component.

{{< note >}}
Harmonia is young. The API may still change before 1.0.0.
{{< /note >}}

## When Harmonia is worth it

Harmonia's value is highest when:

- A codebase has many repeated UI fragments (navigation, cards, dialogs) whose contracts are implicit and fragile
- Multiple teams share templates and need guaranteed parameter and slot contracts
- You want component discipline without adopting a SPA or a heavy component framework
- Build-time verification of template expressions matters more than raw render speed

It is probably not the right choice when:

- Raw throughput is the dominant constraint and templates are simple
- The team is deeply invested in Thymeleaf dialects or Spring EL and cannot migrate
- You need runtime-instantiated Java component objects with their own state and events, Wicket-style

## Conclusion

Server-side Java templating has spent decades getting better at rendering data. Harmonia's contribution is to bring the part frontend developers now take for granted: components with declared inputs, named slots and contracts verified before the application runs. If you have ever wished your Thymeleaf fragments behaved like React components, without leaving the server, give [Harmonia](https://github.com/marccollin/harmonia/tree/v0.5.0) a try, and tell me what you think.
