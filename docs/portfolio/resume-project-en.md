# English résumé project entry

**CaseCircuit | Multi-Tenant Enterprise Service Request & Workflow Platform | Independent full-stack project**

- Built a Java 25 and Spring Boot modular monolith with a React frontend, covering tenant administration, end-to-end ticket workflows, versioned business calendars and SLA policies, real-time notifications, and operational analytics.
- Enforced tenant and object scope with Spring Security, membership RBAC, tenant-filtered MyBatis queries, and composite MySQL foreign keys. Verified the workflow and permission boundaries across two synthetic tenants on MySQL 9.7.2 over TLS.
- Used InnoDB row locks, ETags, and idempotency receipts to handle ticket number allocation and competing assignment requests. Implemented a transactional outbox, deduplicated inbox, and SSE catch-up, with rollback and concurrent delivery tested in the local database.
- Applied 14 incremental Liquibase changesets while preserving existing schema history and data, for 29 changesets in total. Captured nine MySQL execution plans and cut cold home-page JavaScript gzip transfer by 59.2% in a local Edge comparison. A separate 36-operation local synthetic benchmark used two concurrent clients and measured read P95 of 7.02–13.73 ms.

The figures describe a local portfolio project and its documented test conditions. [Phase 6 evidence](../implementation/phase-6-acceptance.md) · [Final acceptance](../implementation/phase-7-acceptance.md)
