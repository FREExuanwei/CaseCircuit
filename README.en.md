# CaseCircuit

**From Request to Resolution.**

Multi-Tenant Enterprise Service Request & Workflow Platform

![Java 25](https://img.shields.io/badge/Java-25-214b77?style=flat-square)
![Spring Boot 4.1.3](https://img.shields.io/badge/Spring%20Boot-4.1.3-28604b?style=flat-square)
![React 19](https://img.shields.io/badge/React-19-214b77?style=flat-square)
![TypeScript 6](https://img.shields.io/badge/TypeScript-6-214b77?style=flat-square)
![MySQL 9.7 LTS](https://img.shields.io/badge/MySQL-9.7%20LTS-28604b?style=flat-square)
[![MIT License](https://img.shields.io/badge/License-MIT-4a5366?style=flat-square)](LICENSE)

[简体中文](README.md) · [Quick start](docs/quickstart.md) · [Architecture and documentation](docs/README.md) · [User guide](docs/usage.md)

CaseCircuit is a multi-tenant service desk for receiving, assigning, and resolving enterprise requests. Requesters submit tickets, dispatchers assign them, agents work against SLA targets, and managers review audit history and operational trends. The responsive interface supports desktop and mobile in dark and light themes.

<img src="docs/screenshots/notification-dark.png" width="940" alt="Dark notification inbox showing a synthetic ticket assignment"/>

## Core features

| Area | Capabilities |
| --- | --- |
| Organization | Sign-in, memberships, RBAC, and object-level authorization |
| Tickets | Draft, submit, assign, transfer, reply, pause and resume, resolve, close, and reopen |
| Service levels | Versioned SLA policies and business calendars, response and resolution targets, breach checks and catch-up |
| Notifications | Transactional outbox, durable inbox, real-time SSE and reconnect catch-up |
| Reporting and attachments | Trends, service levels, and workload analytics; private attachments disabled by default |

## Architecture

```mermaid
flowchart LR
    UI["React + TypeScript"] -->|"HTTPS / JSON + SSE"| SEC["Spring Security"]
    subgraph APP["Spring Boot modular monolith"]
        SEC --> CORE["Identity, tenant, tickets, SLA, analytics"]
        SEC --> SSE["Notification inbox and SSE"]
        CORE --> SQL["MyBatis-Plus + MyBatis XML"]
        CORE --> OUT["Transactional outbox"]
        OUT --> SSE
        OUT --> SQL
        SSE --> SQL
        CORE --> FILES["Private attachments: disabled by default"]
    end
    SQL --> MYSQL[("MySQL")]
    LIQ["Liquibase: separate migration role"] --> MYSQL
```

The diagram shows application components and dependencies. Windows local HTTPS health mode has been verified. Docker Compose and Nginx are separate deployment templates. [Architecture](docs/architecture.md) · [Database](docs/database.md) · [API](docs/api.md)

## Technical highlights

- **Tenant and object isolation.** Authorization checks the active membership and RBAC, then the requester, assignee, or organization scope. SQL includes tenant predicates, and composite foreign keys constrain relationships.
- **Ticket concurrency and transactions.** The workflow has 9 states and 16 transitions. ETags reject stale updates and idempotency keys support safe retries. Transactions coordinate changes to tickets, history, SLA, and the outbox.
- **Business-time SLA.** Versioned calendars capture time-zone rules, working intervals, and exceptions. A waiting-on-requester interval can pause resolution. Reopening starts a separate cycle.
- **Reliable delivery and reporting.** The outbox persists events and a unique inbox constraint prevents duplicate deliveries. SSE signals clients to refresh durable state. Reports aggregate in SQL, while React splits route and chart code.

## Quick start

Use Java 25 and Node.js 24. Run these commands from the repository root in Windows PowerShell. The Maven Wrapper is included.

```powershell
Push-Location backend
.\mvnw.cmd -B -ntp package
Pop-Location
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
node .\deploy\windows\casecircuit.mjs start --mode health
```

| Mode | Purpose |
| --- | --- |
| Windows HTTPS health mode | Built UI and health diagnostics; use `status` to inspect and `stop` to stop this instance |
| Isolated H2 business demo | Use the test classpath, synthetic data and local Edge for the ticket, SLA and notification scenarios |
| MySQL runtime configuration | Configure a dedicated database, TLS and a least-privilege runtime account. Use separate credentials for Liquibase migrations |

[Build and run](docs/quickstart.md) · [MySQL and container configuration](docs/deployment.md)

## Screenshots

<table>
<tr>
<td valign="top"><strong>Light analytics</strong><br/><img src="docs/screenshots/analytics-light.png" width="620" alt="Light analytics dashboard with synthetic data"/></td>
<td valign="top"><strong>Mobile ticket · 390 px</strong><br/><img src="docs/screenshots/ticket-mobile.png" width="220" alt="Mobile ticket detail with the attachment feature disabled"/></td>
</tr>
</table>

Screenshots use synthetic data from an isolated environment.

## Quality and limitations

Recorded local checks include 67 backend tests, 35 frontend tests, real MySQL 9.7.2 business integration and 29 migrations, and Windows HTTPS start and stop. In the Phase 6 local Edge cold-load comparison, home-page compressed JavaScript transfer fell 59.2%. These measurements cover that local run. [Quality and testing](docs/quality.md)

`0.2.0-local` is for study, portfolio use and restricted local demonstrations. Production deployment, the Phase 7 MySQL reliability recheck, and real encrypted backup and restoration remain unverified. Production attachment scanning and storage controls are pending, so upload and download are disabled by default. Container templates have static checks. [Known limitations](docs/limitations.md)

## License

Project-authored source and synthetic screenshots are licensed under the [MIT License](LICENSE), copyright FREExuanwei (2026). Third-party components retain their own terms. [Third-party notices](THIRD-PARTY-NOTICES.md)
