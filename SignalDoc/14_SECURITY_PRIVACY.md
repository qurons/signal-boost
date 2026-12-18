# SignalBoost AI --- Security, Privacy & Compliance Engineering

## 1. Scope and disclaimer

This is an engineering control baseline, not legal advice or a complete
jurisdictional compliance determination. Before launch in each market,
obtain qualified legal/privacy review for applicable laws, store rules,
telecom rules, consumer protection, and data transfer requirements.

## 2. Data inventory

  --------------------------------------------------------------------------
  Data category     Example              Sensitivity       Default
  ----------------- -------------------- ----------------- -----------------
  Radio metrics     RSRP/RSRQ            Technical         Local-first
                                         telemetry         

  Performance       throughput/latency   Technical         Local-first
                                         telemetry         

  Coarse location   region bucket        Potentially       Crowd opt-in
                                         identifying       

  Exact location    GPS coordinates      Sensitive         Not collected by
                                                           default

  Account           email/auth subject   Personal          Optional account

  Device info       model family/OS      Potentially       Minimized
                                         identifying       

  Logs              error metadata       Operational       PII-scrubbed

  AI context        findings/evidence    Potentially       Minimized
                                         sensitive         
  --------------------------------------------------------------------------

## 3. Privacy principles

-   lawfulness, fairness, transparency;
-   purpose limitation;
-   data minimization;
-   accuracy;
-   storage limitation;
-   integrity/confidentiality;
-   accountability.

These align with GDPR principles but applicability and lawful basis must
be assessed per region.

## 4. Consent model

Separate purposes: - local diagnostics; - cloud history/sync; - AI
processing by external provider if applicable; - crowdsourced
measurement; - optional analytics.

Consent record includes purpose, policy version, choice, timestamp, and
withdrawal. Do not bundle unrelated purposes into one toggle.

## 5. Location controls

-   No exact location collection by default.
-   No background location in MVP.
-   Request the least scope needed for the feature.
-   Explain the feature before OS prompt.
-   If a location-derived crowd cell is required later, process exact
    coordinates transiently and retain only approved coarse aggregate.
-   Ensure app behavior matches Play/App Store disclosures.

## 6. Security architecture

-   TLS 1.2+ (or current platform baseline) for all remote traffic.
-   OIDC Authorization Code + PKCE.
-   Short-lived access tokens.
-   Refresh token secure storage.
-   Backend authorization per resource.
-   RBAC for admin.
-   Rate limiting and abuse protection.
-   Request validation and size limits.
-   Database least privilege.
-   Secrets manager.
-   Encryption at rest.
-   Backup encryption.
-   Audit sensitive operations.
-   SAST, dependency scan, secret scan, container scan.
-   SBOM and signed artifacts.
-   Regular dependency patching.

## 7. Threat model

  -----------------------------------------------------------------------
  Threat                  Example                 Controls
  ----------------------- ----------------------- -----------------------
  Spoofing                forged session/account  OIDC, authorization

  Tampering               manipulated metric      validation, anomaly
                          submission              flags

  Repudiation             admin changes rule      immutable audit

  Disclosure              location or token leak  minimization,
                                                  encryption, redaction

  DoS                     repeated speed tests    quotas, rate limits

  Privilege escalation    admin API abuse         RBAC, MFA for admin
  -----------------------------------------------------------------------

## 8. AI security

-   Prompt injection: measurement/user fields treated as untrusted.
-   Data leakage: redact PII, secrets, precise location.
-   Excessive agency: no device-control tools for model.
-   Insecure output: schema validation and allowlisted action codes.
-   Model denial-of-service: token/time/cost budgets.
-   Supply-chain risk: approved provider/model.
-   Hallucination: evidence validator and abstention.
-   Logging: never log full sensitive prompt/response by default.

## 9. Deletion and user rights

Implement: - account deletion request; - local history deletion; - cloud
history deletion; - export where applicable; - consent withdrawal; -
downstream deletion workflow; - status and audit trail.

Backups and legally required records may have separate retention.
User-facing copy must explain actual deletion timelines and exceptions.

## 10. Store policy controls

Google Play: - minimum permission scope; - background location only when
core and justified; - in-app prominent disclosure; - Data Safety
consistency; - SDK data collection inventory.

Apple: - App Privacy disclosures match actual collection; - data
processed only on-device may be treated differently from data
transmitted to server; - third-party SDK behavior included in
disclosure; - privacy policy and deletion flow available.

Recheck official policy at every submission.

## 11. Incident response

Severity: - SEV1: confirmed broad sensitive-data exposure or account
compromise. - SEV2: material service/security degradation. - SEV3:
limited impact or contained issue. - SEV4: low-risk defect.

Runbook: 1. detect and triage; 2. contain; 3. preserve evidence; 4.
assess data/region/subjects; 5. notify internal owner and counsel; 6.
comply with applicable notification duties; 7. remediate; 8.
post-incident review.

## 12. References

-   GDPR principles:
    https://commission.europa.eu/law/law-topic/data-protection/information-business-and-organisations/principles-gdpr_en
-   GDPR Regulation: https://eur-lex.europa.eu/eli/reg/2016/679/oj/eng/
-   EDPB data protection basics:
    https://www.edpb.europa.eu/sme/learn-the-basics/data-protection-basics_en
-   Google Play sensitive permissions:
    https://support.google.com/googleplay/android-developer/answer/16558241
-   Apple App Privacy:
    https://developer.apple.com/app-store/app-privacy-details/
