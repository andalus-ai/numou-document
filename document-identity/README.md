# Document Identity Integration

This is an optional deployment integration module. It is deliberately outside the default
Document Maven reactor so the core Document adapter can be built without resolving the
Identity adapter artifact.

## Build

1. Install the shared Numou Core prerequisites.
2. Install the Document storage provider reactor with `mvn -B -ntp -f documents/pom.xml install -DskipTests`.
3. Install the Document domain/application/adapter reactor with `mvn -B -ntp -f document/pom.xml install -DskipTests`.
4. Ensure `tech.kayys.numou:numou-identity-adapter:0.1.0-SNAPSHOT` is available.
5. Run:

```bash
mvn -B -ntp -f document-identity/pom.xml verify
```

The bridge delegates authorization to Identity's `AuthorizationService`. Do not add
local role/permission evaluation here or duplicate Identity policy.
