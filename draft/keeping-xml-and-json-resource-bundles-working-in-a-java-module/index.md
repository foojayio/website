---
title: "Keeping XML and JSON Resource Bundles Working in a Java Module"
date: "2026-01-01"
description: "In a Java module, a ResourceBundle.Control no longer loads XML or JSON bundles. Here is how to keep them working on both the module path and the class path."
authors:
  - "clyde-gerber"
image: "hero.jpg"
categories:
  - "Java Core"
  - "JVM"
related_posts: []
---

`ResourceBundle` reads `.properties` files and bundle classes by itself. Many applications keep their text in
other formats (such as XML or JSON) and use a `ResourceBundle.Control` to read them. The Javadoc of
`ResourceBundle.Control` even shows how, with an XML example. That works on the class path, but once the
application becomes a named module, it stops working: the JDK refuses a custom control there.

Below, an application that reads XML bundles through a control moves to the module path and keeps its XML
bundles working through a provider interface, the mechanism the JDK offers instead. The result is one jar that runs
on both paths with the same bundles and the same `getBundle` calls.

All the code is in a small example project on GitHub,
[clydegerber/resource-bundles-module-path](https://github.com/clydegerber/resource-bundles-module-path). Its
script builds one jar and runs it on the module path and on the class path. The output shown here comes from
JDK 25, and the code needs JDK 17 or later.

## The starting point

The application keeps its messages in `java.util.Properties` XML files in the package `com.example.app`:

```
com/example/app/Messages.xml
com/example/app/Messages_fr.xml
com/example/app/Messages_de.xml
```

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE properties SYSTEM "http://java.sun.com/dtd/properties.dtd">
<properties>
    <entry key="greeting">Bonjour</entry>
</properties>
```

A small `ResourceBundle` subclass holds the entries of one file:

```java
public class XmlResourceBundle extends ResourceBundle
{
    private final Properties props = new Properties();

    public XmlResourceBundle(InputStream stream) throws IOException
    {
        props.loadFromXML(stream);
    }

    @Override
    protected Object handleGetObject(String key)
    {
        return props.getProperty(key);
    }

    @Override
    protected Set<String> handleKeySet()
    {
        return props.stringPropertyNames();
    }

    @Override
    public Enumeration<String> getKeys()
    {
        // keySet() adds the keys of the parent bundles, as the getKeys contract requires.
        return Collections.enumeration(keySet());
    }
}
```

and a control tells `getBundle` to look for `.xml` files and how to read them:

```java
public class XmlControl extends ResourceBundle.Control
{
    @Override
    public List<String> getFormats(String baseName)
    {
        return List.of("xml");
    }

    @Override
    public ResourceBundle newBundle(String baseName, Locale locale, String format,
                                    ClassLoader loader, boolean reload) throws IOException
    {
        String resource = toResourceName(toBundleName(baseName, locale), "xml");
        try (InputStream stream = loader.getResourceAsStream(resource))
        {
            return null == stream ? null : new XmlResourceBundle(stream);
        }
    }
}
```

A JSON version differs only in what reads the stream. The rest of the article applies to it unchanged.

The control reaches `getBundle` in one of two ways. Either each call passes it:

```java
ResourceBundle.getBundle("com.example.app.Messages", locale, new XmlControl());
```

or the application registers a `ResourceBundleControlProvider`, which hands the control to plain `getBundle`
calls, so the call sites don't mention it:

```java
public class XmlControlProvider implements ResourceBundleControlProvider
{
    @Override
    public ResourceBundle.Control getControl(String baseName)
    {
        return baseName.startsWith("com.example.app.") ? new XmlControl() : null;
    }
}
```

The provider is registered in `META-INF/services/java.util.spi.ResourceBundleControlProvider`, a file whose one
line is `com.example.app.XmlControlProvider`.

## What happens on the module path

Give the application a `module-info.java`, put its jar on the module path, and both ways fail, as the Javadoc
of `getBundle` states: when a method that takes a control "is called in a named module, the method will throw an
`UnsupportedOperationException`. Any service providers of `ResourceBundleControlProvider` are ignored in named
modules." The plain calls therefore fall back to the default lookup, which knows nothing about
`.xml` files, and end in `MissingResourceException`.

The JDK's replacement for a control in a named module is a provider interface.

## A provider interface for the bundles

A provider interface is a service interface, named after the bundle, that extends
`java.util.spi.ResourceBundleProvider`. For the base name `com.example.app.Messages`, the JDK looks for the
interface `com.example.app.spi.MessagesProvider`: the bundle's package, then `spi`, then the simple name followed
by `Provider`. A base name without a package, such as a bundle named just `Messages` at the root of the jar, has
no provider interface, so such a bundle has to move into a package first. The interface declares no methods of its
own, because it inherits `getBundle(String, Locale)` from `ResourceBundleProvider`. Its only job is to give the JDK
a name to look up:

```java
package com.example.app.spi;

import java.util.spi.ResourceBundleProvider;

public interface MessagesProvider extends ResourceBundleProvider
{
}
```

When code in a named module calls `getBundle(baseName, locale)`, the JDK checks whether that module declares
`uses` for the interface. If it does, then for each candidate locale it asks the implementations found by
`ServiceLoader` in turn and takes the first bundle one of them returns. An implementation returns `null` for a
locale it doesn't have, which lets the next one answer. The bundles found for the candidate locales are linked
into the usual parent chain.

The implementation does what `XmlControl.newBundle` did, with one change in where it reads the file:

```java
public class MessagesProviderImpl extends AbstractResourceBundleProvider implements MessagesProvider
{
    @Override
    public ResourceBundle getBundle(String baseName, Locale locale)
    {
        String resource = toBundleName(baseName, locale).replace('.', '/') + ".xml";
        try (InputStream stream = getClass().getModule().getResourceAsStream(resource))
        {
            return null == stream ? null : new XmlResourceBundle(stream);
        }
        catch (IOException e)
        {
            // As on the class path, a file that can't be read is skipped, and the parent bundle is used.
            return null;
        }
    }
}
```

`AbstractResourceBundleProvider` supplies `toBundleName`, which turns the base name and locale into a name such
as `com.example.app.Messages_fr`. Its own `getBundle` reads only classes and `.properties` files, and its
constructor rejects any other format name with an `IllegalArgumentException`, so the XML reading has to go in an
override like this one. When a file can't be read, the override returns `null` rather than throwing. The JDK then
uses the parent bundle, as it does on the class path when a control's `newBundle` throws, whereas an exception
thrown by a provider would escape `getBundle`.

The module declares both sides of the service:

```java
module com.example.app
{
    uses com.example.app.spi.MessagesProvider;
    provides com.example.app.spi.MessagesProvider with com.example.app.internal.MessagesProviderImpl;
}
```

Both the `uses` and `provides` clauses are needed: without either of them every call ends in
`MissingResourceException`. The `spi` package doesn't have to be exported when only the module itself loads the
bundles.

With that, the plain calls work on the module path. The example prints one line per call: the path it ran on,
the way it called `getBundle` (`plain` here), the locale it asked for, and the greeting it got back:

```
module path, plain, en: Hello
module path, plain, fr: Bonjour
module path, plain, de: Hallo
```

### Calling the control from the provider

An obvious shortcut is to keep `XmlControl` as it is and have the provider call its `newBundle` with the
module's class loader. That fails because the XML files are in the package `com.example.app`, which the module
encapsulates, and `ClassLoader.getResourceAsStream` finds resources in a module's packages only when the package
is opened to everyone. `Module.getResourceAsStream`, called from a class in the same module, reads them
regardless.

Adding `opens com.example.app;` to the module makes the control's code work inside the provider. That can be a
reasonable first step for a large control, at the cost of opening the package to deep reflection by any code.
Reading through the module keeps the package closed.

## One jar for both paths

An application jar often has to run both ways, because a module descriptor doesn't stop anyone from putting the
jar on the class path, where `module-info.class` is ignored. There the JDK doesn't consult provider interfaces at
all, and the control is still the way to read XML.

The jar can carry both mechanisms, and each path uses its own:

| | Class path | Module path |
|---|---|---|
| `XmlControl`, through `META-INF/services/java.util.spi.ResourceBundleControlProvider` | used | ignored |
| `MessagesProvider`, through `uses` and `provides` in `module-info` | ignored | used |

The XML files stay where they were, and `XmlResourceBundle` does the reading in both cases. What has to change
are the call sites that pass the control, because those throw on the module path. Written as plain calls, they
work on both paths:

```
module path, plain, en: Hello
module path, plain, fr: Bonjour
module path, plain, de: Hallo
class path, plain, en: Hello
class path, plain, fr: Bonjour
class path, plain, de: Hallo
```

### When the control provider isn't found

The JDK loads `ResourceBundleControlProvider` implementations once, with the system class loader. An application
whose classes come from another class loader, such as a plugin, a web application in a container or an
executable jar with its own loader, never has its control provider seen. Plain calls then find no XML bundles on
the class path.

The way around it is to pass the control on the class path only, and route every call through one method:

```java
public final class Bundles
{
    private static final ResourceBundle.Control CONTROL = new XmlControl();

    public static ResourceBundle get(String baseName, Locale locale)
    {
        if (Bundles.class.getModule().isNamed())
        {
            // The JDK finds this module's provider through its uses declaration.
            return ResourceBundle.getBundle(baseName, locale);
        }
        return ResourceBundle.getBundle(baseName, locale, CONTROL);
    }
}
```

The output is the same as above on both paths, and this version works without the `META-INF/services` file.

If you take this route, send every load of these bundles through the method. The JDK caches bundles by base name,
locale and class loader or module, and the control isn't part of the key. A plain call made first finds no XML
and caches the failure, and a later call with the control then gets the same `MissingResourceException` without
the control being asked.

### jlink

A runtime image built with `jlink` needs nothing more, since the provider is in the application's own module:

```bash
jlink --module-path jars --add-modules com.example.app --output image
```

## Checklist

To keep XML or JSON bundles that a control used to read working in a named module, with the same jar still
usable on the class path:

1. Give every bundle a base name with a package, moving any bundle at the root of the jar into a package and
   changing the calls that load it.
2. Move the reading code into a class both paths can call, like `XmlResourceBundle` here.
3. Add the provider interface `<package>.spi.<Name>Provider`, extending `ResourceBundleProvider`.
4. Implement it by reading the file through `getClass().getModule().getResourceAsStream`, returning `null` when the
   file is missing or can't be read.
5. Declare `uses` and `provides` for it in `module-info.java`.
6. Keep the control for the class path, registered through `ResourceBundleControlProvider` or passed by a method
   that checks `Module.isNamed()`.
7. Replace calls that pass the control unconditionally.

Each bundle name needs its own provider interface, so an application with many bundles repeats steps 3 to 5 for
each of them.

## Letting a library do it

The [i18n-core](https://javai18n.dev/libraries/core/) library, which I maintain, reads bundles from JSON and XML
files as well as classes and `.properties` files, and it works this way. On the class path it uses its own
control, registered as a `ResourceBundleControlProvider`. On the module path it follows the provider interface
convention above, and the application implements each interface by extending the library's
`AssociativeResourceBundleProvider`, which does the reading.

In addition to handling these differences between the module path and the class path, the library supports typed
entries in JSON and XML bundles and bundles that follow the class hierarchy. Its page, linked above, describes the
rest.
