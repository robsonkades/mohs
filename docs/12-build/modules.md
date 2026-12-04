# Modules and publishing

Status: Active · Last Reviewed: 2026-09-05 · Source of Truth: Repository

## What is published, and what is not

| Module | Published | Notes |
| --- | --- | --- |
| `mohs-cron` | Yes | |
| `mohs-api` | Yes | Carries `module-info.java` |
| `mohs-engine` | Yes | Carries `module-info.java` |
| `mohs-store-jdbc` | Yes | `Automatic-Module-Name` only — see below |
| `mohs-rest` | Yes | `Automatic-Module-Name` only |
| `mohs-ui` | Yes | Resources only; no Java |
| `mohs-test` | Yes | `Automatic-Module-Name` only |
| `mohs-spring-boot-starter` | Yes | |
| `mohs-bom` | Yes | The bill of materials |
| `mohs-demo` | **No** | A development application |
| `mohs-benchmark` | **No** | Load and chaos harnesses |

## JPMS: two module systems, deliberately

| Module | Form | Reason |
| --- | --- | --- |
| `mohs-cron`, `mohs-api`, `mohs-engine` | Real `module-info.java` | |
| `mohs-store-jdbc`, `mohs-test`, `mohs-rest`, `mohs-spring-boot-starter` | `Automatic-Module-Name` in the manifest | Each has a recorded reason |
| `mohs-ui` | Neither — a resources-only jar with no Java to name | Its module name is filename-derived; nothing imports it |

`mohs-api`'s `module-info` states the point of the exercise in its own comment: the module is 100%
contract, so it exports everything — **the value is the other side**, establishing that the internal
modules stop exporting what is `public` today only because the language offered no alternative.

The four modules with a manifest entry only:

| Module | Why no `module-info` |
| --- | --- |
| `mohs-store-jdbc` | A **split package**: four engine test classes live under `io.mohs.engine` in this module's test sources, and JPMS forbids one package spanning two modules |
| `mohs-test` | The same |
| `mohs-rest` | Nothing internal to hide — it is all controllers and DTOs, and Spring must reach everything reflectively. Also, the servlet API arrives as an *optional transitive* dependency, which the compiler does not put on the module path |
| `mohs-spring-boot-starter` | Reached reflectively by Spring Boot's auto-configuration import; a stable name (`io.mohs.autoconfigure`) is all a module path needs from it |

In all four cases the name is **fixed in the manifest rather than derived from the jar's filename**,
so a consumer using JPMS gets a stable module name.

## The BOM has no parent, on purpose

`mohs-bom` is the only module in the reactor without `<parent>`, and that **is** the point:

> A BOM is imported with `<scope>import</scope>`, and the import resolves the **effective** model —
> so everything it inherited from `mohs-parent` would travel with it, including the parent's own
> import of `spring-boot-dependencies`. An application importing `mohs-bom` **before** Spring Boot's
> own BOM would have its versions pinned to ours, silently. A BOM manages the artifacts it names and
> nothing else.

The price is a repeated version literal: bumping the reactor's version requires touching the BOM too.

## Consuming Mohs

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>io.github.robsonkades</groupId>
      <artifactId>mohs-bom</artifactId>
      <version>${mohs.version}</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>

<dependencies>
  <dependency>
    <groupId>io.github.robsonkades</groupId>
    <artifactId>mohs-spring-boot-starter</artifactId>
  </dependency>

  <!-- optional: the dashboard bundle -->
  <dependency>
    <groupId>io.github.robsonkades</groupId>
    <artifactId>mohs-ui</artifactId>
  </dependency>

  <!-- optional: MutableClock / InMemoryJobStore for your own tests -->
  <dependency>
    <groupId>io.github.robsonkades</groupId>
    <artifactId>mohs-test</artifactId>
    <scope>test</scope>
  </dependency>
</dependencies>
```

The starter pulls in `mohs-engine`, `mohs-store-jdbc`, `mohs-rest` and their transitive
dependencies. **`spring-boot-starter-webmvc` is `<optional>`** in both `mohs-rest` and the starter —
the actuator pattern. An application without it gets the engine and no controllers, and
`MohsRestAutoConfiguration` never loads.

You also need a JDBC driver for your dialect; Mohs declares none at compile scope.

## The transitive footprint

What a consumer inherits from the starter:

| Group | Artifacts |
| --- | --- |
| Spring Boot | `spring-boot-starter`, `spring-boot-autoconfigure`, `spring-boot-starter-jdbc`, `spring-boot-starter-jackson` |
| Spring Framework | `spring-core`, `spring-context`, `spring-tx`, `spring-jdbc` |
| Metrics | `micrometer-core` |
| Logging | `slf4j-api` |
| Annotations | `jspecify` |
| Ids | `io.github.robsonkades:uuidv7` |

**No message broker client, no HTTP client, no cloud SDK, no cache client.** Verified against every
module POM.

## Release process

Version is `0.0.1-SNAPSHOT` everywhere, and nothing has been released yet — but the pipeline exists.

| Prerequisite | Status |
| --- | --- |
| `<licenses>` in the POM | Present — a Maven Central requirement |
| `LICENSE` and `NOTICE` in every jar's `META-INF` | Present |
| `<name>`, `<description>`, `<url>` | Present |
| A BOM | Present |
| Stable module names | Present |
| `<scm>`, `<developers>`, `<issueManagement>` | Present, in the parent **and** in `mohs-bom` (which has no parent to inherit from) |
| `distributionManagement` | Present — the Central Portal's snapshot repository |
| Sources and Javadoc jars | Present, attached on **every** build; `mohs-ui`, which has no Java, ships an empty javadoc jar because Central requires one per artifact |
| GPG signing | Present, behind `gpg.skip` (default `true`) |
| Reproducible-build timestamp | Present — `project.build.outputTimestamp` |
| Release upload | Central Portal Publisher API, `USER_MANAGED`; no Maven execution in the credentialed job |
| CI | `.github/workflows/maven.yml`, full `verify` with the frontend |

Sources and Javadoc are attached on every build rather than behind a profile on purpose: an artifact
that only gets its sibling jars during the release run is an artifact whose release run is the first
time anyone discovers the Javadoc does not compile.

### Releasing

`.github/workflows/release.yml` is dispatched manually from `main`, with a non-SNAPSHOT version.
It separates three authorities:

1. **`prepare`** runs only a reviewed Python standard-library helper. It changes the reactor's
   own version fields, including the parentless BOM, before any build dependency executes.
   It atomically pushes the version commit and tag, then passes the immutable commit SHA onward.
   Repository credentials are supplied only to the push step, not persisted by checkout.
2. **`build`** checks out that exact SHA with `contents: read` and no persisted credentials.
   It runs the full Maven reactor, including tests and the frontend, and the dependency-advisory
   gate. It rejects tracked source mutations, then uploads a manifest and the fixed release
   artifact set. No release secrets are available to Maven, npm, tests or build plugins.
3. **`publish`**, in the `release` environment, loads its helper scripts from the original
   reviewed dispatch SHA. It downloads the build artifact by ID from the same run and checks
   its version, independently supplied source SHA, exact file set, sizes and hashes. Each POM
   must match the trusted version-only transformation byte for byte. It then signs opaque
   prebuilt files and uploads a repository-layout ZIP through the Central Portal API. It never
   executes Maven, npm, JARs, downloaded scripts or project build configuration.

The fixed set contains 34 files: parent and BOM POMs, plus a POM and main/sources/Javadoc JARs for
each of eight library modules. Demo, benchmark, internal tests JARs and repository metadata are
excluded. Symlinks, hard links, unexpected files, modified POMs and mismatched manifests fail
before any artifact is signed. The temporary signing keyring is removed even after failure.

Upload uses `USER_MANAGED`, preserving the former `autoPublish=false` behavior. The workflow
waits for Central validation and creates a **draft** GitHub release. Publish the validated
deployment in the Central Portal, then publish the GitHub draft. The deployment ID is recorded
in the job log and summary as soon as upload succeeds. See the
[Portal API](https://central.sonatype.org/publish/publish-portal-api/) and
[bundle requirements](https://central.sonatype.org/publish/requirements/).

The tag reserves the version before the build. If build or publication fails, re-run failed jobs
of the original run; do not dispatch the same version again or move its tag. Uploaded build inputs
are retained for seven days. If Central already accepted an upload, inspect its recorded deployment
ID before retrying to avoid duplicate staged deployments. An expired artifact requires a deliberate
new release decision; the publisher never silently rebuilds with secrets present.

Four secrets, exposed only to the relevant `publish` step: `CENTRAL_USERNAME`, `CENTRAL_PASSWORD`,
`MAVEN_GPG_PRIVATE_KEY`, `MAVEN_GPG_PASSPHRASE`. Keep them in the protected `release` environment.
Configure required reviewers and restrict that environment to `main`. Protect `main`, version tags,
workflow files and `.github/scripts/`; grant the preparation job only the narrowly required push
authority. A YAML environment name alone does not establish those hosted protections.

The isolation prevents build code from executing with publishing credentials. It does not prove
that a compromised compiler or dependency produced trustworthy JAR contents: dependency review,
advisory scanning and release approval remain necessary.

The publisher's local regression suite uses only disposable files and fake signers/network
responses: `python3 -I .github/scripts/test_release.py` and
`python3 -I .github/scripts/test_central_upload.py`. It checks tampered POMs even when their manifest
hash is recomputed, rejected links/extra files, safe archive layout and manual-publication semantics.

### What is still missing, and is not in this repository

1. The `io.github.robsonkades` namespace verified in the Central Portal — automatic for an
   `io.github.*` namespace owned by the GitHub account, no DNS involved. OSSRH was retired in June
   2025, so the Portal is the only route.
2. A GPG key published to a keyserver.
3. Bumping `project.build.outputTimestamp` at each release — it is the release's date, and leaving
   it stale is the only way it can be wrong.
4. Required-review protection for `main`, reconciled with the preparation job's minimal push
   authority. On 2026-11-15, the `release` environment was configured for `main` with maintainer
   approval, and `v*` tags were protected against update/deletion. Those settings were read back
   through the GitHub API; see the [hardening report](../08-security/security-hardening-2026-11.md).
5. The four publication secrets in the protected environment; none were registered when checked
   on 2026-11-15.

## Versioning policy

Not documented in the repository. What **is** documented is the **compatibility contract**, which is
the part a consumer needs:

| Element | Contract |
| --- | --- |
| `Mohs`, `MohsLifecycle`, `Batch`, `BatchBuilder`, `JobContext` | **May gain methods in minor releases.** Do not implement them |
| `ExecutionListener`, `ExecutionInterceptor`, `ActorResolver` | Stable extension points |
| Sealed types | May grow freely — nothing outside can implement them, so a new method is always binary-compatible |
| The REST API | Versioned in the path (`/v1`) |
| The database schema | Forward-only, applied by you. `V2` explicitly preserved a column to support rollback to the previous jar |
| The shard hash | **Contract, pinned by literal values in a test.** Changing it requires a data migration |
| Metric names **and label values** | Contract — the first saved dashboard freezes that vocabulary |

There are no `@Deprecated` elements in the tree: the compatibility constructor `JobDefinition` once
carried was removed, because nothing has been released and there is no compatibility to keep.
