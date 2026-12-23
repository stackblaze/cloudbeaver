# Stackblaze communal CloudBeaver

One shared CloudBeaver instance for **all Stackblaze users**. It is not a
per-addon deploy and not a public self-serve login.

## Access model

```
User (Kubero UI) → Access tab → Open database
  → POST /api/apps/.../db/cloudbeaver/session
  → Kubero provisions CB connection + ACL for that user + addon only
  → one-time handoff → https://api.stackblaze.cloud/cb
  → Kubero proxy injects X-User → CloudBeaver reverseProxy login
  → Navigator shows only granted connection(s)
```

| Concern | Rule |
|---------|------|
| Who can open | Authenticated Kubero users with `app:read` on the addon |
| What they see | Only connections Kubero granted for their identity |
| Entry URL | `https://api.stackblaze.cloud/cb` (via handoff) — **not** a public Ingress |
| Credentials | Addon Secret (same as `/db/access`); no user paste into Adminer |

## Deploy

Two deployments run this image:

| Where | Entry | Deployed by |
|-------|-------|-------------|
| Legacy central instance (kubero cluster, ns `cloudbeaver`) | `https://api.stackblaze.cloud/cb` via the Kubero proxy | this repo's `deploy.yaml` (release → `kubectl set image`) |
| **Per-region instance** (services cluster, ns `cloudbeaver`, plus `cloudbeaver-dev` on us-west-1) | `https://db.<region>.stackblaze.cloud` behind the edge sidecar | `stackblaze/region-provisioner` — `cloudbeaver.yml` / `cloudbeaver-dev.yml`, image pinned in `ansible/group_vars/all.yml` (`cloudbeaver_image`) |

- Image: `ghcr.io/stackblaze/cloudbeaver:<tag>` — tags are `v25.2.0-sb.N`, minted by
  `auto-tag-on-main.yaml` on every `devel`/`main` push and built from source by
  `docker-release.yaml` (`deploy/docker/stackblaze/Dockerfile`).
- Namespace: `cloudbeaver` (ClusterIP only)
- Kubero env (helm `cloudbeaver.enabled`): `CLOUDBEAVER_INTERNAL_URL`,
  `CLOUDBEAVER_ADMIN_*`, `CLOUDBEAVER_PUBLIC_PATH=/cb`

Do **not** expose CloudBeaver with a public Ingress in prod — that bypasses
scoped handoff and risks cross-tenant visibility for admin logins.

### What the image needs from the pod

- **It runs as `USER dbeaver` (UID/GID 8978)**, unlike `dbeaver/cloudbeaver`
  which runs as root. The workspace volume must be writable by that GID
  (`securityContext.fsGroup: 8978`). With the wrong fsGroup the server cannot
  write `workspace/` and never listens on 8978 — the symptom is a 502 from
  whatever fronts it (this took every region down on 2026-08-30).
- The baked `conf/cloudbeaver.conf` hardcodes `rootURI: /cb`. A deployment that
  serves it at `/` overrides that in `workspace/.data/.cloudbeaver.runtime.conf`
  (`server.rootURI`, `server.serviceURI`) — the runtime file is merged over the
  main one on start, so no rebuild is needed (this is what the regional install
  does).
- The workspace is disposable: connections are provisioned per session by
  kubero-server and users are reverse-proxy identities. When rolling BACK to an
  older build, drop the workspace PVC instead of debugging an H2 downgrade.

## Config profile

[`cloudbeaver.conf`](./cloudbeaver.conf) / [`deploy/k8s/cloudbeaver.conf`](../../deploy/k8s/cloudbeaver.conf):

- `reverseProxy` + `local` auth
- `supportsCustomConnections: false`
- Anonymous access off
- `enabledDrivers` — the drivers kubero-server hands out sessions for
  (`cloudbeaver-access.service.ts` driverId map):

| Add-on | driverId | Provider |
|--------|----------|----------|
| PostgreSQL (CNPG `Cluster`, communal logical DBs) | `postgresql:postgres-jdbc` | upstream |
| MariaDB / MySQL | `mysql:mariaDB`, `mysql:mysql8` | upstream |
| **Valkey / Redis** (`Valkey`, `Redis`, `RedisCluster`, `KuberoAddonRedis`) | `redis:redis` | **this fork** — `server/bundles/io.stackblaze.dbeaver.ext.redis` (native, Jedis 5.2; `PING` on connect, `INFO server` for the version, keys under `db<N>` in the navigator). Upstream CE has no Redis provider (Enterprise-only), so the community image can never open a Valkey add-on. |
| ClickHouse | `clickhouse:com_clickhouse` | upstream |
| S3 (RustFS `Tenant`) | `s3:rustfs` | this fork — `io.stackblaze.dbeaver.ext.rustfs` |
| DuckDB companion for S3 | `duckdb:duckdb_jdbc` | upstream (embedded; needs `enabledDrivers`) |
| MongoDB / FerretDB / DocumentDB | `mongodb:mongodb` | this fork — `io.stackblaze.dbeaver.ext.mongodb` |
| OpenSearch (`OpenSearchCluster`, HTTPS 9200) | `opensearch:opensearch_jdbc` | this fork — `io.stackblaze.dbeaver.ext.opensearch` declares it on the generic provider with the jars bundled from `server/drivers/opensearch` ([opensearch-project/sql-jdbc](https://github.com/opensearch-project/sql-jdbc) 1.4.0.1, Apache-2.0). Upstream `generic:opensearch` only downloads from Maven at connect. kubero-server passes `useSSL`, `trustSelfSigned`, `hostnameVerification=false` for the self-signed listener. Read-only. |
| Kafka (Strimzi, PLAINTEXT 9092) | `kafka:kafka` | this fork — `io.stackblaze.dbeaver.ext.messaging` (native, Apache Kafka client 4.3, Apache-2.0). Topics with partitions, copies and messages; the Data tab shows the newest messages (200 by default, at most 1000). Joins no consumer group, commits no offsets. No user or properties. CloudBeaver must reach **every broker at its advertised address**: a tunnel to one port is not enough. |
| RabbitMQ (`RabbitmqCluster`) | `rabbitmq:rabbitmq` | this fork — same bundle, over the management HTTP API: the port is **15672**, not AMQP's 5672, and the user needs the `management` tag or more. Virtual hosts → queues; a database name limits the tree to that virtual host. The Data tab of a classic queue peeks at up to 200 messages from its head: they stay in the queue, but come back marked as redelivered. A quorum queue has a Data tab only while it has **no delivery limit** (`delivery-limit: -1` by policy or operator policy, as the HA switch sets it): with one (20 by default) each peek counts toward it, and RabbitMQ then drops or dead-letters the message. RabbitMQ 4.2 puts messages back at the end of a quorum queue, so they are shown only while at most 32 are ready, and all are taken, to keep their order. Do not remove such a policy later: peeks raised the delivery counts, and messages over the new limit go the next time they are put back. Streams have none either: the API cannot read them. |

The runtime gate wins over this file once a runtime config exists on the
workspace — see [`deploy/k8s/ensure-drivers-enabled.mjs`](../../deploy/k8s/ensure-drivers-enabled.mjs).
The regional install asserts every required driver is present **and enabled**
after each rollout (`cloudbeaver_required_drivers` in region-provisioner) and,
for the dev instance, opens a real `redis:redis` connection against a throwaway
Valkey pod.
