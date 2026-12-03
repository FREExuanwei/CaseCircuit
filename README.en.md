# CaseCircuit

**From Request to Resolution.**

[中文 README](README.md) · [Architecture](docs/implementation/current-architecture.md) · [Final acceptance](docs/implementation/phase-7-acceptance.md)

CaseCircuit is a backend-oriented full-stack portfolio project for multi-tenant service requests and ticket workflows. Requesters submit work, dispatchers assign it, agents respond against SLA targets, and managers review audit trails and operational analytics.

Planned core development is complete. **`0.2.0-local`** is the final edition for restricted local demonstrations, personal study, and portfolio use. Production deployment remains unverified.

![CaseCircuit analytics with synthetic data](docs/screenshots/analytics-light.png)

- Spring Security sessions and CSRF protection, tenant and object-level authorization, composite foreign keys and role-based views.
- Java 25, Spring Boot 4.1.3, MyBatis-Plus and XML, React 19, Vite and Ant Design.
- MySQL 9.7 LTS, Connector/J and Liquibase. The local 9.7.2 integration reached 29 changesets and used a least-privilege application account over TLS.
- Versioned business calendars and policies, assignment concurrency controls, an atomic outbox, deduplicated notifications and SSE catch-up.
- Private attachments remain disabled by default until a trusted scanner and deployment-specific storage controls have been verified.

## Run locally

Use Java 25 and Node 24. From the extracted distribution, run `node .\deploy\windows\casecircuit.mjs start --mode health`. Use `status` and `stop` with the same script. The verified local HTTPS mode serves the frontend and health diagnostics at `https://127.0.0.1:8443` without connecting to MySQL. Use the workspace's isolated H2 browser tests for a synthetic business walkthrough.

[Backend build](backend/README.md) · [Frontend build](frontend/README.md) · [Windows native deployment](docs/implementation/windows-native-deployment.md) · [Production configuration](docs/implementation/production-configuration.md)

```powershell
mvn -B -ntp -f backend/pom.xml package
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
```

The source includes the ticket workflow, versioned SLA policy and business calendars, tenant checks at both service and persistence layers, and a transactional outbox with durable inbox delivery. [Workflow states](docs/implementation/workflow-state-machine.md) · [Data model](docs/phase-0/05-DATABASE-DESIGN.md)

## Evidence and boundaries

See the acceptance report for tests, actual deployment, backup and restore outcomes, and release levels. Performance figures cover the documented local synthetic workload.

Phase 6 MySQL 9.7.2 TLS, workflow and migration results remain valid. The Phase 7 TLS verification timed out, and the local MySQL service was then found stopped. The Phase 7 reliability scenarios, encrypted backup, independent restore and post-restore checks were unexecuted.

The last local acceptance recorded 67 backend and 35 frontend tests. The H2 two-process reliability run, MySQL integration, and local HTTPS smoke are documented separately. The Docker, Nginx, and CI setup has static evidence. The 59.2% reduction in cold home-page gzip JavaScript transfer was measured on the documented local workload.

## License

Project-authored source and synthetic product screenshots are licensed under the [MIT License](LICENSE). Third-party components retain their own licenses. [Third-party notices](THIRD-PARTY-NOTICES.md)

[Acceptance](docs/implementation/phase-7-acceptance.md) · [Known limitations](docs/implementation/known-limitations.md) · [Release checklist](docs/implementation/final-release-checklist.md)

[Dark notification center](docs/screenshots/notification-dark.png) · [Mobile ticket](docs/screenshots/ticket-mobile.png) · [Light analytics](docs/screenshots/analytics-light.png)

[Résumé entry](docs/portfolio/resume-project-en.md) · [Demo](docs/portfolio/product-demonstration-guide.md) · [Source learning roadmap](docs/portfolio/source-code-learning-roadmap.md)
