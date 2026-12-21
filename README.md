# javaopengraph

A Java 17 library for creating, validating, and exchanging BloodHound OpenGraph data. It is the Java counterpart to [bhopengraph](https://github.com/p0dalirius/bhopengraph).

## Build

Run `mvn verify` with JDK 17 or newer. The build produces a library JAR and a self-contained `-cli.jar` under `target/`. Run `mvn install` to use the current build from another local Maven project.

```xml
<dependency>
    <groupId>io.github.p0dalirius</groupId>
    <artifactId>javaopengraph</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

## Create a graph

```java
import io.github.p0dalirius.javaopengraph.Edge;
import io.github.p0dalirius.javaopengraph.Node;
import io.github.p0dalirius.javaopengraph.OpenGraph;
import io.github.p0dalirius.javaopengraph.Properties;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

OpenGraph graph = new OpenGraph("Inventory");
graph.addNode(new Node("rack-42", List.of("Rack"),
        new Properties(Map.of("name", "Rack 42"))));
graph.addNode(new Node("shelf-3", List.of("Shelf")));
graph.addEdge(new Edge("rack-42", "shelf-3", "Contains"));

var validation = graph.validateGraph();
if (!validation.isValid()) {
    throw new IllegalArgumentException(String.join(", ", validation.errors()));
}
if (!graph.exportToFile(Path.of("inventory.json"), true, 2)) {
    throw new IllegalStateException("Could not write inventory.json");
}
```

Use `Endpoint.byId`, `Endpoint.byName`, or `Endpoint.byProperty` with `Edge.withEndpoints` to specify how an endpoint is resolved. An optional kind filter narrows the match. Property matchers use `equals` and are combined with AND.

```java
import io.github.p0dalirius.javaopengraph.Endpoint;
import io.github.p0dalirius.javaopengraph.PropertyMatcher;

graph.addEdge(Edge.withEndpoints(
        Endpoint.byId("rack-42"),
        Endpoint.byProperty(List.of(new PropertyMatcher("serial", "SN-003")), "Shelf"),
        "Contains"));
```

A node has up to three ordered kinds. Property values are finite JSON primitives or homogeneous Java lists of primitives. Node IDs and edge endpoints and kinds are immutable so graph keys stay stable after insertion. Nodes expose kind and property mutation methods, and edges expose property mutation methods.

Property matcher identities preserve the distinction between integer and decimal JSON values and between positive and negative decimal zero. Integer values support up to 4,300 digits. Decimal values retain their parsed precision and must fit within the reference Python library's finite floating-point range.

## Read and inspect payloads

- `importFromJson`, `importFromFile`, and `importFromMap` merge records into an existing graph and update its source kind. Records with the same identity are replaced. An invalid payload leaves the graph untouched. Malformed JSON passed directly to `importFromJson` throws `IllegalArgumentException`.
- `exportToFile` writes JSON or a single-member ZIP containing `payload.json`. Use `OpenGraph.exportZip` to write multiple named JSON members. ZIP member names are flat, such as `racks.json`.
- `OpenGraph.loadZip` reads each member independently and accepts UTF-8, UTF-16, and UTF-32 member content. `importFromFile` can merge ZIP members with the same source kind and distinct node and edge identities.
- `findPaths` returns distinct, directed, cycle-free vertex sequences in breadth-first order. The depth limit counts vertices, including both endpoints. `getConnectedComponents` returns weakly connected components. Local lookup, traversal, and removal use ID-matched endpoints. BloodHound resolves name and property matchers at ingestion.

## Structured OpenGraph

Use `ExtensionDefinition` to author the definition JSON installed in BloodHound and check a payload against it.

```java
import io.github.p0dalirius.javaopengraph.ExtensionDefinition;

var definition = new ExtensionDefinition(
        Map.of("name", "ExampleInventory", "display_name", "Example inventory",
                "namespace", "Example", "version", "v1.0.0"),
        List.of(Map.of("name", "Example_Asset", "display_name", "Asset")),
        List.of(Map.of("name", "Example_Contains")));

OpenGraph payload = new OpenGraph();
payload.addNode(new Node("rack-42", List.of("Example_Asset")));
payload.addNode(new Node("shelf-3", List.of("Example_Asset")));
payload.addEdge(new Edge("rack-42", "shelf-3", "Example_Contains"));

var result = definition.validateGraph(payload);
if (!result.isValid()) {
    throw new IllegalArgumentException(String.join(", ", result.errors()));
}
String definitionJson = definition.exportJson(2);
String payloadJson = payload.exportJson(2);
```

`ExtensionDefinition.fromJson` and `fromMap` load existing definitions. Use `validateGraph(payload, true)` to check Enterprise environment links as well as declarations.

## CLI

```sh
java -jar target/javaopengraph-0.1.0-SNAPSHOT-cli.jar info --file inventory.json
java -jar target/javaopengraph-0.1.0-SNAPSHOT-cli.jar validate --file inventory.zip --json
java -jar target/javaopengraph-0.1.0-SNAPSHOT-cli.jar showpaths --file inventory.json \
  --start-node-id rack-42 --end-node-id shelf-3 --max-depth 4 --json
```

`validate` exits with status 0 for valid data, 1 for invalid or unreadable data, and 2 for invalid arguments. ZIP validation checks every member independently.
