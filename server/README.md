# Structured Data Journal - Backend Server

Backend synchronization and persistence server for the Structured Data
Journal application, built with Clojure, HTTP-Kit, Reitit, Buddy Auth,
and Datahike.

## Features

- **Sync & Storage API**: REST endpoints for bi-directional journal syncing,
  merging changes, and document storage.
- **Authentication**: HTTP Basic Auth with hashed user credentials.
- **Database**: In-memory storage with optional continuous sync to Datahike
  (durable Datalog SQLite storage).
- **Containerization**: Containerfile and Podman Kubernetes Quadlet
  definitions for container deployments.

## Getting Started

### Run Server in Development

Run on port 6000 with in-memory storage (press `Ctrl+C` to stop):

```bash
clj -M:run-m 6000
```

Run connected to Datahike (SQLite persistence):

```bash
clj -M:run-m 6000 /path/to/datahike/journal.sqlite
```

### Running Tests

Run the test suite using Cognitect test-runner:

```bash
clj -T:build test
# or
make test
```

### Building the Standalone Uberjar

```bash
clj -T:build uber
# or
make uber
```

The resulting JAR is written to:
`target/structured-data-logger-server-standalone.jar`

Run the compiled JAR:

```bash
java -jar target/structured-data-logger-server-standalone.jar 6000
```

## API Endpoints & Examples

### 1. Health Check (Ping)

```bash
curl -s http://localhost:6000/journal/api/ping
# Response: pong
```

### 2. User Registration

```bash
curl -s -X POST \
  -H 'Content-Type: application/json' \
  -d '{"id":"alice","login":"alice@example.com","password":"secret123"}' \
  http://localhost:6000/journal/api/register
```

### 3. Sync Journal Entries

Send a batch of journal entries or deletions:

```bash
curl -s -u alice@example.com:secret123 -X POST \
  -H 'Content-Type: application/json' \
  -d '{"since-tx-id":0,
       "operations":[{"client-tx-id":"tx-1",
                      "op":"put",
                      "entry":{"id":"entry-1",
                               "timestamp":"2026-09-14T20:00:00Z",
                               "description":"Jogged 3 miles",
                               "data":{"mileage":3.0,
                                       "shoes":"running"}}}]}' \
  http://localhost:6000/journal/api/sync/alice
```

### 4. Fetch Synced Entries

```bash
curl -s -u alice@example.com:secret123 \
  http://localhost:6000/journal/api/document/alice
```

## Running the Server Container

### 1. Build the Container Image

Build the server uberjar and container image:

```bash
make container
```

This tags the image as `localhost/structured-data-logger-server:latest`.

### 2. Run Server Pod via Kubernetes YAML

Run the server with Datahike storage in a foreground pod:

```bash
make run-server
# or
podman kube play --wait structured-data-logger-server.yaml
```

Run the server with Datahike storage in a background pod:

```bash
make start-server
# or
podman kube play structured-data-logger-server.yaml
```

Stop the server pod:

```bash
make stop-server
# or
podman kube down structured-data-logger-server.yaml
```

### 3. Backup and Restore (Dump & Load)

The server jar includes built-in `dump` and `load` commands, and the
container image provides `/usr/local/bin/dump-db` and
`/usr/local/bin/load-db` for streaming backup/restore to/from EDN format.

#### Dump Database to EDN

```bash
# Locally:
java -jar target/structured-data-logger-server-standalone.jar \
  dump /var/lib/datahike/journal.sqlite > backup.edn

# Via Podman container:
podman run --rm \
  -v structured-data-logger-datahike-data:/var/lib/datahike \
  localhost/structured-data-logger-server:latest \
  dump-db /var/lib/datahike/journal.sqlite > backup.edn
```

#### Load / Restore Database from EDN

```bash
# Locally:
java -jar target/structured-data-logger-server-standalone.jar \
  load /var/lib/datahike/journal.sqlite < backup.edn

# Via Podman container:
podman run --rm -i \
  -v structured-data-logger-datahike-data:/var/lib/datahike \
  localhost/structured-data-logger-server:latest \
  load-db /var/lib/datahike/journal.sqlite < backup.edn
```

#### Recount Index Branch Counts

```bash
# Locally:
java -jar target/structured-data-logger-server-standalone.jar \
  recount /var/lib/datahike/journal.sqlite

# Via Podman container:
podman run --rm \
  -v structured-data-logger-datahike-data:/var/lib/datahike \
  localhost/structured-data-logger-server:latest \
  recount-db /var/lib/datahike/journal.sqlite
```

#### Merging New Data into an Existing Journal

`load-db` is intended for full backup/restore (it overwrites `tx-log` and
`last-tx-id`). To merge new entries into an existing journal so connected
clients receive them on their next sync, `POST` `"put"` operations to
`/journal/api/sync/<journal-id>` with HTTP Basic Auth:

```json
{
  "since-tx-id": 0,
  "operations": [
    {
      "client-tx-id": "a1b2c3d4-unique-tx-id",
      "op": "put",
      "entry": {
        "id": "e1f2g3h4-unique-entry-id",
        "timestamp": "2026-11-27T19:30:00Z",
        "description": "Evening walk",
        "data": {
          "mileage": 2.5,
          "mood": "good"
        }
      }
    }
  ]
}
```

Example `curl` command (passing HTTP Basic Auth credentials with
`-u <email>:<password>`):

```bash
curl -s --basic -u your@email.com:yourpassword -X POST \
  -H 'Content-Type: application/json' \
  -d '{"since-tx-id":0,
       "operations":[{"client-tx-id":"a1b2c3d4-unique-tx-id",
                      "op":"put",
                      "entry":{"id":"e1f2g3h4-unique-entry-id",
                               "timestamp":"2026-11-27T19:30:00Z",
                               "description":"Evening walk",
                               "data":{"mileage":2.5,
                                       "mood":"good"}}}]}' \
  http://localhost:6000/journal/api/sync/<journal-id>
```

- `client-tx-id`: unique string per operation (used to deduplicate retries).
- `entry.id`: unique non-blank string (reusing an existing ID updates it).
- `entry.timestamp`: non-blank ISO-8601 UTC string.
- `entry.description` and `entry.data`: optional (use lower-kebab-case keys
  in `data` to match the web UI).

### 4. Install as a Systemd User Quadlet

For automated background startup on boot:

```bash
loginctl enable-linger
mkdir -p $HOME/.config/containers/systemd
cp structured-data-logger-server.kube \
   structured-data-logger-server.yaml \
   $HOME/.config/containers/systemd/
systemctl --user daemon-reload
systemctl --user start structured-data-logger-server
systemctl --user status structured-data-logger-server
```
