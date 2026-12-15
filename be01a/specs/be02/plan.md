# BE02 plan

Checkpoint BE01A. Introduce a forward catalog migration and enrich the former supplier entity in place. Use composite ownership FKs, explicit catalog permissions and JDBC predicates. Serialize write authorization against IAM changes and guard lifecycle transitions across API and direct SQL. Use an isolated runner with disposable PostgreSQL and optionally execute the V1 checkpoint before applying forward migrations. Materialize route/sequence docs and field inventory from implementation evidence. Retain the legacy runtime and defer purge to BE08.
