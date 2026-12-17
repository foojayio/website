---
title: "Java Class-File API Hello World"
date: "2027-01-06"
description: "Generate a runnable HelloWorld.class without javac, read it back, then translate it to another language, using the Class-File API that ships with the JDK."
authors:
  - "james-hamilton"
image: "hero.jpg"
categories:
  - "Java Core"
  - "JEPs"
  - "Tutorials"
  - "JVM"
related_posts:
  - "what-is-jvm-bytecode"
  - "java-bytecode-simplified-journey-to-the-wonderland-part-1"
  - "compiling-java-code-executing-bytecode"
---

Writing a “Hello World” program is often a rite of passage for a software engineer when learning a new language.

If you’re a Java developer, you might even remember the first time you typed *public static void main(String[] args)* in your editor of choice. But did you ever wonder what’s inside that “.class” file that the compiler spits out? Let’s look at how we can write a JVM “Hello World” by creating a class file programmatically.

We’ll work through creating a class file for the following simple [Java Hello World application](/java-quick-start/quick-start-tutorial/hello-world/ "Java Quick Start: Hello World").

```java
public class HelloWorld {
    public static void main(String[] args) {
        System.out.println("Hello World");
    }
}
```

By the end of this post you’ll have made your first steps into the world of Java bytecode: being able to generate a Java class file without a Java compiler (OK, technically we’ll still need a Java compiler, since we’re going to write Java code to generate the class file!). The full code [can be found here on GitHub](https://github.com/mrjameshamilton/java-class-file-api-hello-world "Class-File API Hello World code").

## What is a class file anyway?

A Java class file is a container for the compiled Java class, interface, enum or record definitions along with their corresponding members such as fields & methods. The methods in-turn contain the Java bytecode instructions that will be executed by a Java Virtual Machine (JVM).

At a high-level, a Java class file, as [defined in the Java Virtual Machine Specification](https://docs.oracle.com/javase/specs/jvms/se27/html/jvms-4.html), contains the following structure:

![A HelloWorld.class file drawn as a page, divided from top to bottom into: magic, the magic number 0xCAFEBABE used to identify the file as a Java class file; minor_version and major_version, the major and minor version of the class file; constant_pool, a constant pool containing all the literal constants used within the class file; access_flags, access flags indicating whether the class is public, abstract etc; this_class and super_class, the name of the class and its superclass; interfaces, the list of interfaces implemented by the class; fields and methods; and attributes.](class-file.svg)

In this post, we’re going to write code to generate a class that contains a main method and that method will contain bytecode which contains instructions to print “Hello World”.

## Creating a class

So, how can we create a Java class file without starting from Java source code? Technically, a class file is just a bunch of bytes so we could just start writing out a stream of bytes:

```java
DataOutputStream dataOutputStream =
    new DataOutputStream(
    new FileOutputStream("HelloWorld.class"));

dataOutputStream.writeInt(0xCAFEBABE);
//...
dataOutputStream.close();
```

But once we get past the magic number things get more complicated and we’d benefit from a higher-level API to help us out.

This is traditionally where a library like [ProGuardCORE](https://github.com/Guardsquare/proguard-core), [ASM](https://asm.ow2.io/) or [ByteBuddy](https://bytebuddy.net) would come in handy. But the new [Class-File API](https://openjdk.org/jeps/484 "JEP 484: Class-File API") brings the ability to build, read and transform class files to Java without the need for a third-party library.

## The Class-File API

The Java Class-File API is an API introduced in Java 24 (previously previewed as [JEP 457](https://openjdk.org/jeps/457) in Java 22 and again as [JEP 466](https://openjdk.org/jeps/466) in Java 23) that aims to provide a standard API for parsing, generating, and transforming Java class files.

Unlike libraries such as [ProGuardCORE](https://github.com/Guardsquare/proguard-core), [ASM](https://asm.ow2.io/) or [ByteBuddy](https://bytebuddy.net) its scope is smaller: only **parsing**, **generating**, & **transforming** are in-scope while **code analysis** features are explicitly out of scope. The biggest benefit is that it will be a standard Java API that keeps in-sync with the Java class file specification and evolves in-sync with the compiler and virtual machine.

And the API is pretty nice to use! Unlike older libraries like ASM and ProGuardCORE (both 20+ years old), the new API avoids the use of the visitor pattern and instead uses newer Java idioms and features that weren't present when the older libraries were designed.

### Using the API

You'll need at least Java 25 to run the examples in this post - see [how to install Java](/java-quick-start/install-java/ "Java Quick Start: Install Java") if you don't have it yet.

## Writing a Java class file

We'll start with the [Class-File API](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassFile.html "ClassFile class documentation"): first we create an instance of a [ClassFile](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassFile.html "ClassFile class documentation") which we can then fill in with a method and code to print "Hello World".

We don't actually need to provide any information up-front when creating an instance, we can simply call the [of](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassFile.html#of() "ClassFile.of() method") static factory method:

```java
ClassFile helloWorldClass = ClassFile.of();
```

The class can be written to a file *HelloWorld.class* using the [buildTo](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassFile.html#buildTo(java.nio.file.Path,java.lang.constant.ClassDesc,java.util.function.Consumer) "ClassFile.buildTo method") method as follows:

```java
helloWorldClass.buildTo(Path.of("HelloWorld.class"),
    ClassDesc.of("HelloWorld"),
    classBuilder -> {});
```

You can now use the command line tool *javap* to check that we’ve created a valid class file:

```
$ javap -c -v -p HelloWorld.class
Classfile HelloWorld.class
  Last modified 15 Dec 2026; size 62 bytes
public class HelloWorld
  minor version: 0
  major version: 71
  flags: (0x0021) ACC_PUBLIC, ACC_SUPER
  this_class: #2                          // HelloWorld
  super_class: #4                         // java/lang/Object
  interfaces: 0, fields: 0, methods: 0, attributes: 0
Constant pool:
  #1 = Utf8               HelloWorld
  #2 = Class              #1              // HelloWorld
  #3 = Utf8               java/lang/Object
  #4 = Class              #3              // java/lang/Object
{
}
```

Notice that the generated file already contains the class name, version, superclass and a small constant pool containing the strings representing the class and superclass names.

There are, however, no fields or methods in the class!

### All 62 bytes

The file is small enough to look at in full. Here it is in `xxd`:

```
$ xxd HelloWorld.class
00000000: cafe babe 0000 0047 0005 0100 0a48 656c  .......G.....Hel
00000010: 6c6f 576f 726c 6407 0001 0100 106a 6176  loWorld......jav
00000020: 612f 6c61 6e67 2f4f 626a 6563 7407 0003  a/lang/Object...
00000030: 0021 0002 0004 0000 0000 0000 0000       .!............
```

The diagram below splits those bytes into the fields of the class file, eight bytes to a row, numbered by their offset in the file:

![The 62 bytes of HelloWorld.class, eight to a row: magic 0xCAFEBABE (bytes 0-3), minor version 0, major version 71; then the constant pool, boxed, filling bytes 8-47: pool count 5, #1 Utf8 of length 10 "HelloWorld", #2 Class with name #1, #3 Utf8 of length 16 "java/lang/Object", #4 Class with name #3; then access flags 0x0021, this #2, super #4, and zero interfaces, fields, methods and attributes](class-bytes.svg)

The constant pool holds 4 entries, but its count is 5, because entries are numbered from 1.
The other fields refer to entries by number: `this_class` is `#2`, a Class entry whose name is the Utf8 entry `#1`, `HelloWorld`.

## Adding a main method

If you were paying careful attention, you might have noticed that the third parameter to the [buildTo](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassFile.html#buildTo(java.nio.file.Path,java.lang.constant.ClassDesc,java.util.function.Consumer) "ClassFile.buildTo method") method is a function that provides a [ClassBuilder](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassBuilder.html "ClassBuilder class documentation"): this is a key feature of the new API, builders for elements (such as class files) provide other builders to build sub-elements (such as methods).

```java
helloWorldClass.buildTo(Path.of("HelloWorld.class"),
    ClassDesc.of("HelloWorld"),
    classBuilder -> {
        // Here we can use classBuilder to add or transform methods or fields.
    });
```

Adding a method using the [ClassBuilder](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassBuilder.html "ClassBuilder class documentation") is easy with the [withMethod](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassBuilder.html#withMethod(java.lang.String,java.lang.constant.MethodTypeDesc,int,java.util.function.Consumer) "ClassBuilder.withMethod") builder method.

You must provide the access flags, the name and the descriptor in the form of a [MethodTypeDesc](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/constant/MethodTypeDesc.html "MethodTypeDesc class documentation") instance (see “type descriptors”):

```java
ClassFile helloWorldClass = ClassFile.of();
helloWorldClass.buildTo(Path.of("HelloWorld.class"),
    ClassDesc.of("HelloWorld"),
    classBuilder -> classBuilder.withMethod(
        "main",
        MethodTypeDesc.ofDescriptor("([Ljava/lang/String;)V"),
        ACC_PUBLIC | ACC_STATIC,
        methodBuilder -> {}));
```

If you try to run the generated class file now, you’ll receive an error:

```bash
$ java HelloWorld
Error: LinkageError occurred while loading main class HelloWorld
	java.lang.ClassFormatError: Absent Code attribute in method that is not native or abstract in class file HelloWorld
```

We added a method, but the method doesn’t contain any code!

### Type descriptors

As you may have noticed, the descriptor doesn’t look like a Java signature as you would write in Java source code.

The types in descriptors in Java class files are encoded using characters which represent the types on the JVM and class names are always fully qualified, with the "*/*" as a separator instead of "*.*".

For example, the descriptor for the main method in Java (*public static void main(String[] args)*) is *([Ljava/lang/String;)V*.

| Descriptor | Java type |
| --- | --- |
| `B` `C` `D` `F` `I` `J` `S` `Z` | `byte` `char` `double` `float` `int` `long` `short` `boolean` |
| `V` | `void` |
| `L<class name>;` | class, e.g. `Ljava/lang/String;` is `String` |
| `[` | array, e.g. `[I` is `int[]` |

## Java bytecode instructions

We’ll need to add some code to our main method to actually get our Hello World program to print “Hello World”. The code that we need to generate is, of course, Java bytecode.

Since our Hello World program is very simple we’ll just need a few instructions to:

1. load the string “Hello World”
2. execute *System.out.println*

A Java virtual machine is a stack-based machine: many of the instructions deal with pushing and popping from the operand stack. For example, the instruction *ldc* is used to load a constant onto the stack and the invoke instructions will pop their operands from the stack.

In order to execute an instance method, such as [*println*](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/io/PrintStream.html#println(java.lang.Object)), we can use the *invokevirtual* instruction. The first operand for *invokevirtual* is a reference to the instance on which the method will be called: in our case a reference to *System.out*. The *System.out* instance and the string “Hello World” will be popped from the stack and the method will be executed.

In total, for our Hello World program, we’ll need 4 different bytecode instructions:

```mermaid
block-beta
  columns 4
  h1["getstatic<br/>java/lang/System.out"] h2["ldc<br/>“Hello World”"] h3["invokevirtual<br/>java/io/PrintStream.println<br/>(Ljava/lang/Object;)V"] h4["return"]
  space top2["“Hello World”"] space space
  bot1["System.out"] bot2["System.out"] bot3["(empty)"] bot4["(empty)"]
  d1["Pushes a reference<br/>to the System.out<br/>instance onto the stack"] d2["Pushes the constant<br/>“Hello World”<br/>onto the stack"] d3["Pops the reference to<br/>System.out and the<br/>“Hello World” string,<br/>and executes println"] d4["Returns from<br/>a method"]
  classDef label fill:none,stroke:none,font-weight:bold
  classDef desc fill:none,stroke:none
  classDef empty fill:none,stroke-dasharray:4 4
  class h1,h2,h3,h4 label
  class d1,d2,d3,d4 desc
  class bot3,bot4 empty
```

## CodeBuilder

We’ve already added a main method to our program using the [withMethod](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassBuilder.html#withMethod(java.lang.String,java.lang.constant.MethodTypeDesc,int,java.util.function.Consumer) "ClassBuilder.withMethod") builder method, which provided us with a [MethodBuilder](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/MethodBuilder.html "MethodBuilder class documentation") to add a method but so far we don't have any code.

The [ClassBuilder](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassBuilder.html "ClassBuilder class documentation") also provides a [withMethodBody](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassBuilder.html#withMethodBody(java.lang.String,java.lang.constant.MethodTypeDesc,int,java.util.function.Consumer) "ClassBuilder.withMethodBody") builder method that allows us to short-cut to directly adding code if there is no need to modify other method attributes.

The final parameter of [withMethodBody](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassBuilder.html#withMethodBody(java.lang.String,java.lang.constant.MethodTypeDesc,int,java.util.function.Consumer) "ClassBuilder.withMethodBody") is a lambda function that provides a [CodeBuilder](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/CodeBuilder.html "CodeBuilder class documentation") which allows us to build the code for the method.

As we learnt in the previous section we’ll need to generate four instructions: *getstatic*, *ldc*, *invokevirtual* and *return*. The [CodeBuilder](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/CodeBuilder.html "CodeBuilder class documentation") instruction methods closely resemble the JVM instruction set, so our code snippet to print “Hello World” uses 4 methods with familiar names to generate the *getstatic*, *ldc*, *invokevirtual*, and *return* instructions:

```java
import static java.lang.classfile.ClassFile.*;

ClassFile.of().buildTo(Path.of("HelloWorld.class"),
    ClassDesc.of("HelloWorld"),
    classBuilder -> classBuilder.withMethodBody(
        "main",
        MethodTypeDesc.ofDescriptor("([Ljava/lang/String;)V"),
        ACC_PUBLIC | ACC_STATIC,
        codeBuilder -> codeBuilder
            .getstatic(ClassDesc.of("java.lang.System"), "out",
                ClassDesc.of("java.io.PrintStream"))
            .ldc("Hello World")
            .invokevirtual(ClassDesc.of("java.io.PrintStream"), "println",
                MethodTypeDesc.ofDescriptor("(Ljava/lang/Object;)V"))
            .return_()));
```

## Finally, “Hello World”

Using the new Class-File API we’ve written a Java program that produces a Java class file that when executed prints “Hello World”.

You should be able to execute the generated HelloWorld.class file and see the result yourself:

```bash
$ java HelloWorld
Hello World
```

Congratulations! You’ve taken your first step into the world of Java bytecode in which you’ve learnt your first 4 Java bytecode instructions!

## Reading it back

The same API reads class files too. [`ClassFile.parse`](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassFile.html#parse(java.nio.file.Path)) returns a [`ClassModel`](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassModel.html), and the elements of a method's code are sealed types, so a pattern-matching `switch` replaces the visitor that ASM or ProGuardCORE would need:

```java
import static java.lang.IO.println;

void main() throws IOException {
    ClassModel classModel = ClassFile.of().parse(Path.of("HelloWorld.class"));
    for (MethodModel method : classModel.methods()) {
        println(method.methodName() + method.methodType().stringValue());
        method.code().ifPresent(code -> code.forEach(this::print));
    }
}

void print(CodeElement element) {
    switch (element) {
        case FieldInstruction f -> println("  %s %s.%s".formatted(
            f.opcode(), f.owner().asInternalName(), f.name()));
        case ConstantInstruction c -> println("  %s %s".formatted(
            c.opcode(), c.constantValue()));
        case InvokeInstruction i -> println("  %s %s.%s%s".formatted(
            i.opcode(), i.owner().asInternalName(), i.name(), i.type()));
        case Instruction i -> println("  " + i.opcode());
        default -> { }
    }
}
```

```
$ java HelloWorldReader.java
main([Ljava/lang/String;)V
  GETSTATIC java/lang/System.out
  LDC Hello World
  INVOKEVIRTUAL java/io/PrintStream.println(Ljava/lang/Object;)V
  RETURN
```

The `default` branch skips the elements that aren't instructions, such as labels and line numbers; our generated class doesn't have any, but a class compiled by `javac` does. Try printing some `javac` compiled classes and adding more branches to print more of the class file.

## Transforming code

We've seen how we can generate Java bytecode, and also how we can read it from existing class files.
This leads us to the final example: transforming bytecode.
We can use the Class-File API to read class files, transform the code and then write them again.

Our goal is to take as input the original class file, and modify it to print something else:

```bash
$ java HelloWorldTranslator HelloWorld.class "Hallo Wereld"
$ java HelloWorld
Hallo Wereld
```

### Reading and Writing a class file

We'll start with a main method that sets up the inputs:

```java
public static void main(String[] args) throws IOException {
    if (args.length != 2)
        throw new RuntimeException("Expected input and translation");

    var input = Path.of(args[0]);
    var translation = args[1];
}
```

Then add some code to read the input class, apply a transform and write it out again. We'll start with an identity transform:

```java
public static void main(String[] args) throws IOException {
    if (args.length != 2)
        throw new RuntimeException("Expected input and translation");

    var input = Path.of(args[0]);
    var translation = args[1];

    // Create a ClassFile object and parse the input into a ClassModel.
    var cf = ClassFile.of();
    var classModel = cf.parse(input);

    // For now, apply a transform that just passes through all code elements
    // unchanged.
    byte[] newBytes = cf.transformClass(classModel,
        (classBuilder, classElement) -> {
            // TODO: transform specific instructions.
            classBuilder.with(classElement);
        });

    // Overwrite the input file with the new bytes.
    Files.write(input, newBytes);
}
```

If you run this now, the input will be read & overwritten but no changes will be applied.

### Transforming Methods

The [ClassFile.transformClass](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassFile.html#transformClass(java.lang.classfile.ClassModel,java.lang.classfile.ClassTransform)) method takes a [ClassTransform](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassTransform.html) instance to implement transformations on classes.

In the current snippet, we simply pass the [ClassElement](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassElement.html) (which is some component of a class such as a method, field, attribute etc) to the [ClassBuilder](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassBuilder.html); this does not make any changes to the class.

We can transform methods with the [ClassBuilder.transformMethod](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassBuilder.html#transformMethod(java.lang.classfile.MethodModel,java.lang.classfile.MethodTransform)) method, which (similar to ClassFile.transformClass) allows implementing transformations on method elements. A [MethodElement](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/MethodElement.html), like a ClassElement, is some component for a method such as code or attributes.

And since we want to transform code of a method, we'll need to use the [MethodBuilder.transformCode](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/MethodBuilder.html#transformCode(java.lang.classfile.CodeModel,java.lang.classfile.CodeTransform)) method (you might notice a pattern here!) which provides a way to transform [code elements](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/CodeElement.html) (instructions and attributes).

So we can use the following transformer to drill down to the instructions that we want to modify:

```java
byte[] newBytes = cf.transformClass(classModel,
    (classBuilder, classElement) -> {
        if (classElement instanceof MethodModel mm) {
            classBuilder.transformMethod(mm, (methodBuilder, me)-> {
                if (me instanceof CodeModel cm) {
                    methodBuilder.transformCode(cm, (codeBuilder, e) -> {
                        // TODO: Transform specific instructions.
                        codeBuilder.with(e);
                    });
                } else {
                    // Leave everything else as it is.
                    methodBuilder.with(me);
                }
            });
        } else {
            // Leave everything else as it is.
            classBuilder.with(classElement);
        }
    });
```

This is a lot of boilerplate when we just want to transform some instructions! Fortunately, there are some helper methods that remove the boilerplate: we'll use the [transformingMethodBodies](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassTransform.html#transformingMethodBodies(java.lang.classfile.CodeTransform)) method to create the class transform for us. This method directly takes a [CodeTransform](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/CodeTransform.html) and handles the rest, reducing the complexity greatly:

```java
byte[] newBytes = cf.transformClass(classModel,
    transformingMethodBodies((codeBuilder, codeElement) -> {
        // TODO: transform specific instructions.
        codeBuilder.with(codeElement);
    }));
```

### Transforming Instructions

The transformingMethodBodies method takes a CodeTransform function which provides a CodeBuilder and a CodeElement. Our goal is to transform specific instructions and leave the other code elements as they are: we can use the instanceof operator to check for ldc instructions, which load a constant onto the stack, and generate a new instruction with a different constant; and leave any other instruction untouched.

```java
if (codeElement instanceof LoadConstantInstruction ldc
      && ldc.constantValue().equals("Hello World")) {
    codeBuilder.ldc(translation);
} else {
    codeBuilder.with(codeElement);
}
```

```mermaid
flowchart LR
    G["getstatic System.out"] --> G2["getstatic System.out"]
    L["ldc &quot;Hello World&quot;"] -- replaced --> L2["ldc &quot;Hallo Wereld&quot;"]
    I["invokevirtual println"] --> I2["invokevirtual println"]
    R["return"] --> R2["return"]
    subgraph Original
        G
        L
        I
        R
    end
    subgraph Transformed
        G2
        L2
        I2
        R2
    end
```

That's it! You can now use the HelloWorldTranslator on any class file and it will transform all the ldc instructions with the "Hello World" constant string to use the provided translation instead:

```bash
$ javac HelloWorld.java
$ java HelloWorld
Hello World
$ mkdir original && cp HelloWorld.class original/
$ javac HelloWorldTranslator.java
$ java HelloWorldTranslator HelloWorld.class "Hallo Wereld"
$ java HelloWorld
Hallo Wereld
```

### Leftover Constants

If you compare the generated class files, you'll notice very minimal differences (ignoring the filename, checksum and timestamp); we only added a new string constant and used that new constant for the ldc instruction:

```bash
$ diff <(javap -c -v -p original/HelloWorld.class | tail -n +4) \
       <(javap -c -v -p HelloWorld.class | tail -n +4)
37a38,39
>   #29 = Utf8               Hallo Wereld
>   #30 = String             #29            // Hallo Wereld
56c58
<          3: ldc           #13                 // String Hello World
---
>          3: ldc           #30                 // String Hallo Wereld
```

By default, to optimize processing time and minimize changes between the original and transformed class, the original constant pool is used for the transformed class, which means that the original "Hello World" string is still there even though it's not used:

```
$ javap -c -v -p HelloWorld.class
public class HelloWorld
  minor version: 0
  major version: 71
  flags: (0x0021) ACC_PUBLIC, ACC_SUPER
  this_class: #21                         // HelloWorld
  super_class: #2                         // java/lang/Object
  interfaces: 0, fields: 0, methods: 2, attributes: 1
Constant pool:
...
  #13 = String             #14            // Hello World
```

If you prefer to not have the original constant hanging around in the transformed class file, you can use the [ConstantPoolSharingOption.NEW_POOL](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/ClassFile.ConstantPoolSharingOption.html#NEW_POOL) option which will ensure that a new constant pool is created:

```java
byte[] newBytes = cf
        .withOptions(ClassFile.ConstantPoolSharingOption.NEW_POOL)
        .transformClass(classModel, ...);
```

Using this option, the "Hello World" string will no longer appear in the transformed class file:

```bash
$ strings HelloWorld.class | grep "Hello World" | wc -l
0
```

## Next steps

We’ve only just scratched the surface of Java class files, Java bytecode and the new Class-File API. We've shown how to create a class file, read it back and transform it, but we've only changed the constant operand of a single type of instruction. There is, of course, a lot more that can be done with the Class-File API!

For your next steps, take a look at the [JEP](https://openjdk.org/jeps/484 "JEP 484: Class-File API"), the [API documentation](https://docs.oracle.com/en/java/javase/27/docs/api/java.base/java/lang/classfile/package-summary.html "Class-File API documentation"), the [JDK source code](https://github.com/openjdk/jdk/tree/master/src/java.base/share/classes/java/lang/classfile "JDK classfile package source") and, to learn more Java bytecode instructions, the [Java Class File Specification](https://docs.oracle.com/javase/specs/jvms/se27/html/jvms-4.html "Java Class File Specification").

I'd also recommend to watch [Brian Goetz's great talk introducing the new API](https://www.youtube.com/watch?v=pcg-E_qyMOI "A Classfile API for the JDK").

The full code for the Hello World example [can be found here on GitHub](https://github.com/mrjameshamilton/java-class-file-api-hello-world "Class-File API Hello World code"), and the code for the translator [can be found on GitHub here](https://github.com/mrjameshamilton/java-class-file-api-hello-world-translator).

---

*Previously published on [Java Advent](https://www.javaadvent.com/2022/12/jvm-hello-world.html) and as two posts on my blog, [Hello World](https://jameshamilton.uk/java/jvm/programming/2023/10/05/java-class-file-api-hello-world/) and [Hello World Translator](https://jameshamilton.uk/programming/java/2024/03/16/java-class-file-api-hello-world-translator/), combined here into a single, up-to-date tutorial.*
