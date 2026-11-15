# Keycloak roles (DRAFT, not frozen)

- Realm: `cityconquest`
- Roles: `PLAYER`, `MODERATOR`, `ADMIN`

## Until Week 2

Services run with `AUTH=dev`. The caller sends `Authorization: Bearer dev-<playerId>`, for example `Bearer dev-pl_0417`. The service takes the player id from the token suffix and does not verify a signature.
