# Keycloak roles (DRAFT, not frozen)

Realm `cityconquest`, imported from `infra/keycloak/cityconquest-realm.json` by the compose service `keycloak` (profile `auth`, image `quay.io/keycloak/keycloak:26.8.2`).

## Roles

Realm roles: `PLAYER`, `MODERATOR`, `ADMIN`. Every new user gets `PLAYER` by default (the default role `default-roles-cityconquest`).

## Client scopes

`mcp:read` and `mcp:propose`. Each is put into the `scope` claim of the access token.

## Clients

| Client | Kind | Use |
|---|---|---|
| `cc-app` | public, standard flow with PKCE S256 | mobile app; redirect URIs `exp://*`, `cityconquest://*` |
| `cc-console` | public, standard flow with PKCE S256 | Arena Console; redirect `http://localhost:5173/*` |
| `cc-agent` | confidential, service account only | steward agent; default scopes `mcp:read` and `mcp:propose`; secret from `CC_AGENT_CLIENT_SECRET` |
| `cc-dev` | public, direct access grants only | manual checks and scripts |

The `cc-agent` service-account token also carries `PLAYER`, because it is a user of the realm and gets the default role. Endpoints that need `MODERATOR` or `ADMIN` still refuse it.

## Dev users

Password for all three is `KEYCLOAK_DEV_PASSWORD` (`dev` in `.env.example`).

| User | Realm roles |
|---|---|
| `player1` | `PLAYER` |
| `moderator1` | `PLAYER`, `MODERATOR` |
| `admin1` | `PLAYER`, `ADMIN` |

## Addresses

- Issuer, in every token (`iss`): `http://localhost:8180/realms/cityconquest`, whether the token was asked for from the host or from inside compose.
- JWKS from the host: `http://localhost:8180/realms/cityconquest/protocol/openid-connect/certs`
- JWKS inside compose: `http://keycloak:8080/realms/cityconquest/protocol/openid-connect/certs`

## The two `AUTH` modes

`AUTH=dev` is the default. `AUTH=oidc` needs `--profile auth`. Any other value: the ledger refuses to start with "AUTH must be dev or oidc".

### `AUTH=dev`

No signature is checked. The caller sends `Authorization: Bearer dev-<id>`, where `<id>` matches `[A-Za-z0-9._:-]{1,180}`. Anything else gives 401.

| Token | Caller | Authorities |
|---|---|---|
| `dev-moderator` | `moderator` | `ROLE_MODERATOR` |
| `dev-admin` | `admin` | `ROLE_ADMIN` |
| `dev-mcp` | `mcp` | `SCOPE_mcp:read` |
| `dev-mcp-proposer` | `mcp-proposer` | `SCOPE_mcp:read`, `SCOPE_mcp:propose` |
| `dev-<id>` (any other, for example `dev-pl_0417`) | `<id>` | `ROLE_PLAYER` |

### `AUTH=oidc`

- Caller = the JWT `sub`. This is also `player.id`.
- Roles come from `realm_access.roles`, as `ROLE_<role>`.
- Scopes come from `scope`, as `SCOPE_<scope>`.
- The ledger compares `iss` with `OIDC_ISSUER` and fetches the keys from `OIDC_JWK_SET_URI`. No audience check in Week 2.
