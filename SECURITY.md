# Security policy

## Reporting a concern

Please report security issues privately. Once this repository is public, use **Security → Report a vulnerability** on GitHub if the option is available. Otherwise contact the maintainer through a private channel listed on the maintainer's GitHub profile. If neither is available, request a private contact channel in a public issue without including any technical details. Do not post credentials, customer data, tokens, internal URLs or full logs.

Include the affected commit or image ID, observed behavior, expected behavior, impact and any vendor advisory identifiers. Redact sensitive information. Where possible, provide a minimal example using synthetic data. The maintainer will review the report, coordinate a fix and discuss disclosure privately. There is no guaranteed response time or supported production release.

## Spring Boot 4 candidate — January 2, 2027

**Maintainer-reported Trivy results.** These counts cover high and critical package findings. A finding can appear in multiple packages. The totals do not count unique CVEs or establish exploitability.

| Candidate | Critical | High | Total | Reported breakdown |
|---|---:|---:|---:|---|
| Boot 3.5.7 | 15 | 44 | 59 | 48 Java, 6 Ubuntu, 5 Pebble |
| Boot 3.5.16 | 12 | 21 | 33 | 22 Java, 11 Debian |
| Boot 4.2.1 | 0 | 11 | 11 | 0 high or critical Java findings, 11 high Debian findings |

The latest manual scan reported 48 fewer high and critical findings than the original (48 / 59 = 81.36%). The scan was supplied as a summary. Its image digest, scanner database timestamp and full report were unavailable for independent comparison. No findings were suppressed or accepted as exceptions.

### Debian 13 runtime review, January 2, 2027

The maintainer supplied **11 HIGH package findings across 10 CVEs**. The glibc entry occurs twice. All remain open. Debian's tracker marks each reported **source package revision** vulnerable in trixie and lists **no fixed trixie revision** for these IDs. The versions below are Debian unstable fixes for context only. Do not mix unstable packages into the stable runtime. Debian's `no-dsa` notes classify some issues as minor with no dedicated advisory planned. This does not change the reported HIGH counts.

| Debian source | Reported binary packages | Reported revision | Application relevance |
|---|---|---|---|
| glibc | libc6, libc-bin | `2.41-12+deb13u6` | Native runtime exposure is possible. Use of the affected character conversions is unconfirmed. |
| expat | libexpat1 | `2.9.0-1~deb13u1` | The booking API uses JSON. No direct Expat use was identified. Indirect native use remains unverified. |
| util-linux | libuuid1 | `2.41.5-0+deb13u1` | All four records concern mount or namespace operations outside the UUID library. Its presence alone does not establish that the affected tools are installed or reachable. |

| Debian tracker | Source | Trixie status | Unstable fix | Affected operation and interim mitigation |
|---|---|---|---|---|
| [CVE-2026-146838](https://security-tracker.debian.org/tracker/CVE-2026-146838) | glibc | Vulnerable, no-dsa | 2.43-10 | Native conversion in CP1255 or CP1258. Keep a UTF-8 locale and avoid these native conversions. |
| [CVE-2026-113351](https://security-tracker.debian.org/tracker/CVE-2026-113351) | expat | Vulnerable, no-dsa | 2.10.0-1 | Expat parser reset and memory accounting. Avoid reusing parsers across documents and limit memory. |
| [CVE-2026-115506](https://security-tracker.debian.org/tracker/CVE-2026-115506) | expat | Vulnerable, no-dsa | 2.10.0-1 | Delayed XML entity expansion limits. Disable DTDs and entity expansion for untrusted documents. |
| [CVE-2026-117610](https://security-tracker.debian.org/tracker/CVE-2026-117610) | expat | Vulnerable | 2.10.0-1 | External entity processing. Disable external entity handlers. |
| [CVE-2026-118370](https://security-tracker.debian.org/tracker/CVE-2026-118370) | expat | Vulnerable | 2.10.0-1 | Attribute count overflow. Reject untrusted XML before parsing and bound input size. |
| [CVE-2026-137992](https://security-tracker.debian.org/tracker/CVE-2026-137992) | expat | Vulnerable | Unfixed | Duplicate attribute declarations in DTDs. Disallow DTD processing and cap CPU time. |
| [CVE-2026-76642](https://security-tracker.debian.org/tracker/CVE-2026-76642) | util-linux | Vulnerable, no-dsa | 2.42.3-1 | Post-mount hooks. Keep mount helpers and mount privileges out of the service. |
| [CVE-2026-78408](https://security-tracker.debian.org/tracker/CVE-2026-78408) | util-linux | Vulnerable, no-dsa | 2.42.4-1 | Privileged nsenter cgroup handling. Avoid privileged namespace entry and host cgroup access. |
| [CVE-2026-78409](https://security-tracker.debian.org/tracker/CVE-2026-78409) | util-linux | Vulnerable, no-dsa | 2.42.3-1 | Subdirectory mount handling. Avoid delegated subdirectory mounts and host filesystem access. |
| [CVE-2026-78410](https://security-tracker.debian.org/tracker/CVE-2026-78410) | util-linux | Vulnerable, no-dsa | 2.42.3-1 | Restricted bind mounts. Avoid delegated bind mounts and writable host paths. |

These controls are recommendations. Keep the non-root runtime, drop unnecessary capabilities and restrict ingress. Verify the actual image inventory, native libraries, locale and deployment privileges against the image digest before making any reachability decision. When Debian publishes fixes, rebuild from a refreshed base and verify the installed revisions and updated report before closing findings.

### Automated checks

The [CI workflow](.github/workflows/ci.yml) runs a redacted Gitleaks check on fetched history for pushes and pull requests. The scanner container has a read-only repository mount and no network. [Dependabot](.github/dependabot.yml) is configured for weekly dependency updates. These checks do not provide automated package or image vulnerability scanning. That release control remains outstanding.

**CI limitation.** Trivy is not configured or verified in GitHub Actions. CI does not report HIGH and CRITICAL image findings, fail on CRITICAL findings or retain vulnerability reports as artifacts. The uploaded Surefire reports cover tests only. The manual counts above are independent of CI.

### Local verification

The initial Boot 4 build produced image ID `sha256:7977aec860fc0114b826a33fcb6a3f752ba1ea91a5d8c9a7b896fbce05c2787d`. The [original Boot 4 k6 run](benchmarks/2027-01-02-boot-4.2.1.json) is preserved. The local release-candidate tag at final verification pointed to `sha256:9510513c033cbfac968c445378fa9791ab7d0683a6a6e21b680a3682e56ba2ba`. The clean Maven run passed 20 tests on PostgreSQL 16 and Redis 7, including booking ownership and restricted management access. Functional compatibility does not establish security clearance.

The final release check compared SHA-256 content hashes for all 151 files under `BOOT-INF/classes` and `BOOT-INF/lib` in the running image's JAR against the clean local build. All matched. This comparison covers the application payload only. It does not verify the OS packages or identify the maintainer's scanned image.

### Advisory evidence

| Identifier | Applicability and vendor guidance | Disposition |
|---|---|---|
| [CVE-2026-59414](https://spring.io/security/cve-2026-59414/) | Spring lists 3.5.16 in the affected range. The reported modules were Boot autoconfiguration and Actuator autoconfiguration. Spring identifies EndpointRequest and PathRequest matcher behavior as the relevant condition. ApiSecurity uses explicit method and path rules followed by denyAll. It does not configure either affected helper directly. This observation alone does not establish non-applicability. | The vendor lists 3.5.18 under enterprise support and 4.0.10 and 4.1.3 as open-source fixes. Both modules in the locally tested image are 4.2.1, outside the listed ranges. Keep the explicit allowlist. Regression coverage verifies public health without details, restricted management access and booking ownership. |

This Spring advisory was identified in the earlier scan. It is separate from the 11 Debian findings. The latest summary reports no high or critical Java findings. Individual report rows remain unavailable.

### Dependency choices

[Spring Boot 4.2.1](https://spring.io/blog/2026/12/17/spring-boot-4-2-1-available-now/) manages the runtime stack. The target artifacts below were independently available on Maven Central. The resolved releases were tested as a set on Java 21. Crossing a release line requires matching a vendor advisory for that line before claiming a specific CVE is fixed.

| Scanner target | Candidate | Compatibility decision |
|---|---|---|
| Spring Framework 7.0.9 | 7.1.1 | Boot 4.2 managed MVC and Security 7.2.1 |
| Tomcat 10.1.62 | 11.0.30 | Keep Boot's Servlet 6.1 stack together |
| Netty 4.1.137.Final | 4.2.22.Final | Managed transport for Lettuce 7.8.0.RELEASE |
| Jackson 2.21.7 | 3.1.9 | Jackson 3 core and databind with the shared 2.21 annotations artifact. No Jackson 2 databind override. |
| PostgreSQL JDBC 42.7.12 | 42.7.15 | Same maintenance line, tested with PostgreSQL 16 |

Spring Data 4.2.1, Hibernate 7.4.18.Final, Flyway 12.11.0, Micrometer 1.18.1 and Testcontainers 2.0.5 use the parent BOM. [Springdoc 3.3.1](https://github.com/springdoc/springdoc-openapi/releases) is versioned separately. This migration uses the dedicated MVC, resource server and Flyway starters. Redis uses SetCondition.ifAbsent with millisecond expiration. Test requests use Spring RestClient against a random-port server. No schema, database locking order or payment transaction boundary changed.

### Runtime decision

The refreshed [Distroless Java 21 Debian 13 nonroot](https://github.com/GoogleContainerTools/distroless/blob/main/java/README.md) base resolved to the same digest as the 3.5.16 build below. No reduction in the 11 Debian findings is assumed. The [Temurin Alpine and UBI minimal alternatives](https://adoptium.net/installation/containers/) change the native environment or package inventory. Alpine uses musl. A different package inventory alone does not establish remediation. Retain the shell-free runtime, non-root UID/GID 65532 and the compiled Actuator probe until affected packages and vendor dispositions are available. Review updated base images as they become available.

## Historical Spring Boot 3 maintenance record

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

### Historical 3.5.16 verification

The January 2, 2027 local build used `docker build --pull --no-cache`. The runtime base resolved to `gcr.io/distroless/java21-debian13:nonroot@sha256:249e69f52732caa6fe4d316fbad209a624ca9652f9c3f61a0dfc91105bdee0e3`. The tested application image ID was `sha256:55e9a0a22e273a40272179ca1bb7ea853f272ae73bbffa345680681ef2275d5e`. A subsequent rebuild may have a different ID.

All 18 integration tests passed. The [separate candidate run](benchmarks/2027-01-02-boot-3.5.16.json) recorded 130,042 requests and zero unexpected HTTP results. The 500-user race reached both replicas equally, with one successful hold, 499 conflicts and one active allocation. The payment test submitted 100 concurrent confirmations and verified a single payment row. Forced expiry across both schedulers left no stale hold keys. These functional checks do not replace a security assessment.

The second maintainer scan and subsequent migration are recorded above. Test success alone does not establish that a security issue is fixed.

For deployment, supply independent database credentials, a trusted JWT issuer, audience and JWKS endpoint, and private data-service networking. The example environment file contains no signing key. Keep diagnostic logs and temporary token files out of source control. Payments are simulated.
