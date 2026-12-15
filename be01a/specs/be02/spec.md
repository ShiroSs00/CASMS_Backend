# BE02 specification

Apply the pasted BE02 amendment to the existing isolated BE01A module. Preserve the eight IAM mappings and require explicit supplier profiles on creation.

- Actors use live IAM and ownership state. ASM owns supplier profile/setup and coordinates terms, OPS approves contracts and crew commercial rates, ASM independently approves supplier service rates, suppliers own their own products, offerings and menu changes. Admin manages IAM. Cross-tenant object lookups are 404.
- Contract coverage uses inclusive local calendar dates and a duration strictly over three calendar months. Approval freezes commercial terms. Approved rates cannot overlap for an offering across contracts. Crew retains two types and approved day rates.
- Product holds no prices. Menu versions preserve item display/portion snapshots and permit only one active published version per offering, with race-safe approval and retirement. Port/Fleet activation, public catalog, billing, reporting and devices stay outside BE02.
- PostgreSQL 17 must prove both fresh apply and forward upgrade from immutable V1, IAM regression, role denials, ownership, immutability and unique active/approved states.
