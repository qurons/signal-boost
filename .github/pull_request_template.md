## Summary

## Requirement IDs
- e.g. `FR-CAP-001`, `NFR-REL-001`

## Scope and non-scope
- **In scope:**
- **Out of scope:**

## Architecture impact
- ADR references (if any):

## API / database impact
- OpenAPI updated (`backend/openapi/openapi.yaml`)? [ ] Yes / [ ] N/A
- DB migration additive & backward-compatible? [ ] Yes / [ ] N/A

## Privacy and security impact
- New permission or data collection? [ ] No / [ ] Yes (requires human approval)
- PII / tokens / exact GPS absent from logs? [ ] Verified

## Tests and evidence
- Commands run and outputs:
- Device/OEM tests (if platform change):

## Known limitations

## Rollback

## Reviewer checklist
- [ ] Only allowed paths modified (`docs/FILE_OWNERSHIP.md`)
- [ ] `UNAVAILABLE` never mapped to `0`
- [ ] No Android/iOS framework types leaked into shared domain
- [ ] Requirement traceability updated (`docs/TRACEABILITY_MATRIX.md`)
- [ ] CI green
