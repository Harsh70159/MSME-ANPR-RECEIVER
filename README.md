# ANPR Camera Receiver — Spring Boot v2.1

Receives ANPR pushes (plate + image) **directly from the CP Plus camera**, saves them
to the local drive, and syncs them to the central server.
It also feeds a React UI over WebSocket and a vehicle validation API.

> **v2.1 — Python is no longer needed.** Everything the old `ANPR_Server.exe`
> (Python, port 9099) did now runs inside this Java service: camera push handling,
> de-duplication, raw JSON + image storage, `/get_vehicle`. Point the camera at the
> Java port and stop the Python exe. See **Migration from Python** below and
> [`TESTING.md`](TESTING.md) for test URLs and JSON.

---

## Quick Start — Build and Run

### 1. Build (once — rebuild only when the code changes)

```bash
cd anpr-camera-receiver
mvn clean package              # with tests
# or
mvn clean package -DskipTests
```
Output: `target/anpr-camera-receiver-2.0.0.jar`

### 2. Place the plant config file

```
C:/anpr_config/
└── anpr-plant.yml                     ← THE ONLY FILE TO EDIT PER PLANT
```

The config path does not depend on where the jar runs — it is always read from
`C:/anpr_config/anpr-plant.yml` (also when running from the IDE).

### 3. Set the plant in `C:/anpr_config/anpr-plant.yml`

```yaml
anpr:
  plant:
    default-code: UCC
    default-stage: YARD_IN
    cameras:
      "[192.168.1.54]":
        plant-code: UCC
        stage: YARD_IN
```

### 4. Run

```bash
java -jar anpr-camera-receiver-2.0.0.jar
```

The log should show:
```
PLANT CONFIG — file: C:/anpr_config/anpr-plant.yml (found)
PLANT CONFIG — default-code: UCC | default-stage: YARD_IN | cameras mapped: 2
PLANT CONFIG —   camera [192.168.1.54] → plant UCC | stage YARD_IN
```

- Config changed → restart only. No rebuild.
- To keep the file elsewhere: `set ANPR_PLANT_CONFIG=E:/configs/anpr-plant.yml` (or set it in the IDE run configuration)
- On Linux, `ANPR_PLANT_CONFIG` must be set, e.g. `export ANPR_PLANT_CONFIG=/opt/anpr_config/anpr-plant.yml`.
- Always write IP keys as `"[192.168.1.54]"` (quotes + brackets), otherwise Spring drops the dots.

---

## Migration from Python (one-time)

1. Stop / remove `ANPR_Server.exe` (Python). Its `.env` is not used any more.
2. In the camera web UI → **Platform Server** settings, change the port from the
   Python port (9099) to this Java server's `server.port`:

   | Setting | Value |
   |---|---|
   | Server IP | this server's IP |
   | Server Port | Java `server.port` (default `9999`, or what `anpr-plant.yml` sets) |
   | ANPR Image Interface | `/NotificationInfo/TollgateInfo` |
   | Heartbeat Interface | `/NotificationInfo/KeepAlive` |
   | Basic Info Interface | `/NotificationInfo/DeviceInfo` |

   (Or keep the camera unchanged and set `server.port: 9099` in `anpr-plant.yml`.)
3. If some other system called Python's `POST http://<server>:9099/get_vehicle`,
   change only the port — the path, request and response are the same.
4. Optional: copy your old `.env` values into `anpr-plant.yml`:

   ```yaml
   anpr:
     camera-events:
       json-folder: C:/anpr_camera_events/event_json     # was SAVE_FOLDER
       image-folder: C:/anpr_camera_events/event_images  # was IMAGE_FOLDER
       default-camera-ip: 10.236.253.46                   # was CAMERA_IP
       plate-cooldown-seconds: 60                         # was PLATE_COOLDOWN_SECONDS
       noplate-cooldown-seconds: 20                       # was NOPLATE_COOLDOWN_SECONDS
       freshness-seconds: 15                              # /get_vehicle freshness (was hard-coded)
   ```
   `JAVA_API_URL` is gone — records are saved by a direct method call, no HTTP hop.

## What happens on every camera push

```
POST /NotificationInfo/TollgateInfo   (also TrafficViolat, TrafficViolation, ParkingInfo)
  1. Camera IP  ← X-Camera-IP header → camera_ip in body → X-Forwarded-For → sender IP
                  (sender = localhost → anpr.camera-events.default-camera-ip)
  2. Plate / confidence / SnapTime read (plate cleaned to A-Z0-9; noplate/UNKNOWN = unreadable)
  3. De-duplication per camera: same snapshot again, same plate < 60s, noplate < 20s → ignored
  4. Raw JSON  → {json-folder}/{cameraIp}/anpr_event_{ip}_{time}.json
  5. Latest event kept in memory for POST /get_vehicle
  6. Background: image → {image-folder}/{cameraIp}/anpr_event_....jpg
                 readable plate → plant/stage from camera mapping → vehicle record saved
                 (records.jsonl → central sync)
  7. WebSocket broadcast + validation API (unchanged)
  Camera always gets: {"Result":true,"Code":0,"Message":"Success","code":0,"message":"Success"}
```

## ANPR → SVG trip creation

Every accepted detection with a readable plate is sent to the SVG service — only the camera's data:

```
POST https://amzmsmed07.azurewebsites.net/api/anpr/vehicle-event      (basic auth, defaults inside the jar)
{ "vehicleNumber": "<camera plate>", "imageBase64": "<camera image>", "ipAddress": "<camera IP>",
  "confidenceScore": 0.87, "pictureTime": "2026-11-21T10:00:01" }
```

SVG looks the camera IP up in **deviceMaster** (plant_code, location_name, location_code = YARD_IN / GATE_IN / ...)
and runs the existing stage service (Yard-In → trip). No camera mapping in yml.

- Repeated camera hits: plate cooldown 60s; after SVG `SUCCESS` the same plate from the same camera is not
  re-sent for 30 min. `FAILED` answers can retry on the next detection.
- SVG unreachable / 5xx → 3 tries, 2s apart.
- Monitor: `GET /api/anpr/svg/results` · manual test: `POST /api/anpr/svg/send`
- Full flow + test URLs/JSON: [ANPR_FLOW_AND_TESTING.md](ANPR_FLOW_AND_TESTING.md)

## get_vehicle (same as the old Python API)

```
POST /get_vehicle            { "camera_ip": "192.168.1.54" }
GET  /get_vehicle?camera_ip=192.168.1.54
```
```json
{ "status": "success", "camera_ip": "192.168.1.54", "Confidence": 87, "PlateNumber": "RJ14AB1234" }
```
`not_detected` (with nulls) when: no event yet, already returned once (consumed),
older than `freshness-seconds`, or the plate was unreadable.

Status / debugging: `GET /api/anpr/camera-events/status` ·
reset de-duplication: `POST /api/anpr/camera-events/reset`

## Manual record API (still available)

```
POST http://<server>:<port>/api/anpr/cameras/vehicles
Content-Type: application/json
```

```json
{
  "vehicleNumber":   "PB08GH7788",
  "cameraIp":        "192.168.1.54",
  "confidenceScore": 0.97,
  "pictureTime":     "2026-09-22T18:30:00",
  "platePicture":    "data:image/jpeg;base64,/9j/4AAQ..."
}
```

| Field | Required | Notes |
|---|---|---|
| `vehicleNumber` | Yes | |
| `cameraIp` | Yes | Used to look up plant + stage |
| `plantCode` | No | If sent, it is used; otherwise taken from config |
| `plantStage` | No | If sent, it is used; otherwise taken from config |
| `confidenceScore` | No | 0–1, or 0–100 (81 becomes 0.81) |
| `pictureTime` | No | `2026-09-22T18:30:00` or `2026-09-22 18:30:00` |
| `platePicture` | No | base64, with or without the data-url prefix |

Response `201` + `data.platePicturePath` = saved image path. On `400`, check the `errors` list.

View saved records:
```
GET /api/anpr/cameras/vehicles?date=2026-11-04&plantCode=UCC&includeImage=true
```

### Local storage layout

```
{anpr.vehicle-records.path}/{PLANT}/{yyyy-MM-dd}/
    PB08GH7788_YARD_IN_20261104_170100_123.jpg    ← image
    PB08GH7788_YARD_IN_20261104_170100_123.json   ← record (image path instead of base64)
    records.jsonl                                 ← all records of the day, 1 line each
    .sync_checkpoint                              ← how many lines were synced to central
    failed.jsonl                                  ← records central rejected (4xx)
```

The day folder uses the server's receive date, not `pictureTime`.

### Central sync

- Every 2 minutes, new lines in `records.jsonl` are pushed to the Azure central service.
- Central down / 5xx → sync stops at that record and retries 2 minutes later.
- Central rejects a record (4xx) → the record goes to that day's `failed.jsonl`, and the remaining records continue.
- Only the last 7 days of folders are scanned (`anpr.central-sync.backlog-days`).

---

## Architecture

```
CP Plus camera
        │  POST /NotificationInfo/TollgateInfo   (direct — no Python)
        ▼
┌──────────────────────────────────────────────────────────────┐
│               Spring Boot Server  (server.port)                │
│                                                                │
│  AnprController (/NotificationInfo/*)                          │
│      ├─► CameraEventService   (camera IP, dedup, raw JSON)     │
│      │       ├─► CameraPayloadParser  (plate / conf / image)   │
│      │       ├─► CameraEventStore     (latest → /get_vehicle)  │
│      │       └─► CameraEventRecordService (@Async)             │
│      │               ├─► raw image to event_images/{ip}/        │
│      │               ├─► PlantResolverService (ip → plant)      │
│      │               ├─► VehicleRecordStorageService            │
│      │               └─► SvgTripService → SVG /api/anpr/vehicle-event│
│      └─► PlateEventProcessor (@Async)                          │
│              └─► AnprWebSocketHandler → React UI               │
│                                                                │
│  CameraEventController   POST /get_vehicle, status, reset      │
│  CameraVehicleController POST/GET /api/anpr/cameras/vehicles   │
│  CentralSyncService      (@Scheduled → central)                │
│  VehiclePlantValidationController → AnprValidationService      │
└──────────────────────────────────────────────────────────────┘
```

## Configuration Files

| File | Location | Purpose |
|---|---|---|
| `application.yml` | inside the jar | Main defaults (port, paths, sync, logging) |
| `application-dev.yml` | inside the jar | Only with `--spring.profiles.active=dev` (local testing: short waits, local folders, sync off) |
| `anpr-plant.yml` | **`C:/anpr_config/`** (outside the project / jar) | Per-plant settings — overrides `application.yml` |
| `application-test.yml` | `src/test/resources` | Used only by `mvn test` |

Any property can be overridden in `anpr-plant.yml` — for example image path,
record path, central sync URL or server port.

---

## Prerequisites

| Tool | Version |
|---|---|
| JDK | 8+ |
| Maven | 3.8+ |

---

## Other Run Options

```bash
# Dev mode (DEBUG logs, short wait time, central sync off)
java -jar anpr-camera-receiver-2.0.0.jar --spring.profiles.active=dev

# Custom port
java -jar anpr-camera-receiver-2.0.0.jar --server.port=9000
```

Health check: `GET http://<server>:8099/actuator/health`

---

## CP Plus Camera — settings, validation API, WebSocket

Camera Platform Server settings:

| Setting | Value |
|---|---|
| Server IP | your server's IP |
| Server Port | Java `server.port` (default `9999`) |
| ANPR Image Interface | `/NotificationInfo/TollgateInfo` |
| Heartbeat Interface | `/NotificationInfo/KeepAlive` |
| Basic Info Interface | `/NotificationInfo/DeviceInfo` |

Pushes to any other `/NotificationInfo/*` path are logged at INFO level, so you can
see which path the camera is actually using.

### Validation API

```
GET /api/anpr/validate?vehicleNo=RJ14AB1234
```

1. Camera alive check (KeepAlive or plate push in the last 10 minutes)
2. Clear old detection
3. Wait up to 60s for the camera to detect a vehicle
4. Save vehicle images to disk
5. Compare ANPR plate with `vehicleNo` (spaces / dashes ignored)

```json
{
  "matched": true,
  "cameraAlive": true,
  "anprPlate": "RJ14AB1234",
  "registeredVehicleNo": "RJ14AB1234",
  "reason": "Vehicle successfully validated"
}
```

### Manual test (without a real camera)

```bash
curl -X POST http://localhost:8099/api/manual-trigger/gate1 \
     -H "Content-Type: application/json" \
     -d '{"plate":"RJ14AB1234"}'
```

### WebSocket (React UI)

```javascript
const ws = new WebSocket("ws://<server>:8099/ws/anpr");
ws.onmessage = (event) => {
  const data = JSON.parse(event.data);
  console.log("Plate:", data.plateNumber);
  console.log("Camera:", data.cameraLabel);
  console.log("Image:", data.images.vehicleImage); // data:image/jpeg;base64,...
};
```

### Add a camera device ID

Update the `DEVICE_ID_TO_CAMERA` map in `CameraResolverService.java`:

```java
static {
    DEVICE_ID_TO_CAMERA.put("2fc476c5-b233-dd7b-ae9c-b0", "Gate Out Cam - 1");
    DEVICE_ID_TO_CAMERA.put("your-new-device-id-prefix",  "Gate In Cam - 1"); // ← add here
}
```

---

## Troubleshooting

| Problem | Check |
|---|---|
| Camera pushes not arriving | Camera Platform Server port = Java `server.port`; firewall open; `GET /api/anpr/camera-events/status` → `received` counter |
| Plate pushed but no record | Log `[DEDUPLICATION]` (same plate < 60s) or `[ANPR NOTICE]` (noplate); `POST /api/anpr/camera-events/reset` to test again |
| No trip in SVG | `GET /api/anpr/svg/results` → `status`/`responseMsg` — see the answer table in ANPR_FLOW_AND_TESTING.md |
| `/get_vehicle` says `not_detected` | Called more than 15s after the push, already consumed, or wrong `camera_ip` — check `/api/anpr/camera-events/status` |
| Manual POST gets `400` | Read the `errors` list in the response |
| `plantCode not found` | Startup log line `PLANT CONFIG — file: ... (found)`; file is at `C:/anpr_config/anpr-plant.yml` or `ANPR_PLANT_CONFIG` points to it |
| Wrong plant / stage | Startup log `PLANT CONFIG —` lines; IP key written as `"[x.x.x.x]"` |
| Image missing on a record | Log `[STORAGE ERROR]` — the camera sent data that is not a JPEG/PNG/BMP; the record is saved without image |
| Records not reaching central | `CENTRAL-SYNC` log lines; compare `.sync_checkpoint` with line count of `records.jsonl`; check `failed.jsonl` |
| Camera KeepAlive not arriving | Camera Platform Server settings — IP / port correct, port 8099 open in firewall |
| Plate `UNKNOWN` | CP Plus payload structure — check `last_payload.json` and `PlateParserService` logs |
| WebSocket not connecting | `ws://<server>:8099/ws/anpr` — port 8099 open in firewall |
| `validate` API timeout | Bring the vehicle in front of the camera; increase `anpr.validation.wait.seconds` |
