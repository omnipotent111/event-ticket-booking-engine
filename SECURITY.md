# Security policy

## Reporting a concern

Please report security issues privately. Once this repository is public, use **Security → Report a vulnerability** on GitHub if the option is available. Otherwise contact the maintainer through a private channel listed on the maintainer's GitHub profile. If neither is available, request a private contact channel in a public issue without including any technical details. Do not post credentials, customer data, tokens, internal URLs or full logs.

Include the affected commit or image ID, observed behavior, expected behavior, impact and any vendor advisory identifiers. Redact sensitive information. Where possible, provide a minimal example using synthetic data. The maintainer will review the report, coordinate a fix and discuss disclosure privately. There is no guaranteed response time or supported production release.

## Release candidate maintenance record

The original image was reported by the maintainer to have **59 Trivy findings** (15 critical and 44 high), grouped as 48 Java, six Ubuntu and five Pebble Go findings. These totals describe the previous build. They do not establish the exposure or remediation status of any individual issue in a replacement image.

The upgrade uses the Spring Boot parent and its dependency management together. Springdoc is versioned separately. No transitive runtime version overrides, blanket suppressions or scanner exclusions were introduced.

| Component | Previous | Candidate |
|---|---|---|
| Spring Boot | 3.5.7 | 3.5.16 |
| Spring Framework | 6.2.12 | 6.2.19 |
| Spring Security | 6.5.6 | 6.5.11 |
| Spring Data Commons, JPA and Redis | 3.5.5 | 3.5.13 |
| Tomcat | 10.1.48 | 10.1.55 |
| Netty | 4.1.128.Final | 4.1.135.Final |
| Jackson Databind | 2.19.2 | 2.21.4 |
| Micrometer | 1.15.5 | 1.15.12 |
| PostgreSQL JDBC | 42.7.8 | 42.7.11 |
| Hibernate ORM | 6.6.33.Final | 6.6.53.Final |
| Springdoc | 2.8.14 | 2.8.17 |
| Flyway | 11.7.2 | 11.7.2 |
| Testcontainers (test scope) | 1.21.4 | 1.21.4 |

See the [Spring Boot managed versions](https://docs.spring.io/spring-boot/3.5/appendix/dependency-versions/coordinates.html), [Springdoc compatibility matrix](https://springdoc.org/#what-is-the-compatibility-matrix-of-springdoc-openapi-with-spring-boot) and [pgJDBC release notes](https://jdbc.postgresql.org/changelogs/2026-04-28-42.7.11-release/). The effective versions above come from the resolved Maven trees.

**Vendor confirmation.** The [pgJDBC maintainer advisory](https://github.com/pgjdbc/pgjdbc/security/advisories/GHSA-98qh-xjc8-98pq) and its linked release notes identify 42.7.11 as containing the fix for CVE-2026-42198. This verifies a specific fix in the selected driver. The original scan summary does not establish whether that ID was among the 59 findings.

**Support constraint.** Spring identifies [3.5.16 as the final open-source release of 3.5](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/). This is an interim maintenance candidate. Ongoing fixes require a supported line or appropriate commercial support. A major migration requires separate approval.

## Container boundary

The runtime changed from the general-purpose Temurin 21 JRE image to [Distroless Java 21 on Debian 13](https://github.com/GoogleContainerTools/distroless/blob/main/java/README.md). The build uses a separate Maven JDK stage. Only the application JAR and a small compiled health probe are copied from that stage. The runtime uses UID and GID 65532. The image-level probe checks for HTTP 200 from Actuator on loopback without a shell or curl. Compose inherits this probe.

The old Ubuntu package list cannot be carried over to the new distribution. The application does not install Pebble. A fresh image report is required to confirm the runtime package inventory and assess any remaining findings. Builder and runtime images are separate maintenance targets. Record the actual image ID for each review because registry tags can change.

## Release decision

The January 2, 2027 local build used `docker build --pull --no-cache`. The runtime base resolved to `gcr.io/distroless/java21-debian13:nonroot@sha256:249e69f52732caa6fe4d316fbad209a624ca9652f9c3f61a0dfc91105bdee0e3`. The tested application image ID was `sha256:55e9a0a22e273a40272179ca1bb7ea853f272ae73bbffa345680681ef2275d5e`. A subsequent rebuild may have a different ID.

All 18 integration tests passed. The [separate candidate run](benchmarks/2027-01-02-boot-3.5.16.json) recorded 130,042 requests and zero unexpected HTTP results. The 500-user race reached both replicas equally, with one successful hold, 499 conflicts and one active allocation. The payment test submitted 100 concurrent confirmations and verified a single payment row. Forced expiry across both schedulers left no stale hold keys. These functional checks do not replace a security assessment.

**Review pending.** No updated severity counts are available. Keep the candidate private until the maintainer reviews the replacement image report. For each original finding, reconcile its identifier, package path, installed version and fixed version against the relevant vendor notice. Document any unresolved item and its applicability. Test success alone does not establish that a security issue is fixed.

For deployment, supply independent database credentials, a trusted JWT issuer, audience and JWKS endpoint, and private data-service networking. The example environment file contains no signing key. Keep diagnostic logs and temporary token files out of source control. Payments are simulated.
