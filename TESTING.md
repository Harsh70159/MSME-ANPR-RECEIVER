# Testing — camera → Java directly (no Python)

All sample files are in [`test-payloads/`](test-payloads):

| File | What it is |
|---|---|
| `run-tests.bat` | Runs every test below with `curl` (Windows 10+). `run-tests.bat 8099 192.168.1.54` for another port / camera |
| `ANPR-Java-Receiver.postman_collection.json` | Same tests for Postman — set `baseUrl` and `cameraIp` variables |
| `01_tollgate_plate_with_image.json` | CP Plus push, plate `RJ14AB1234`, conf 87, real JPEG in `VehiclePic` |
| `02_tollgate_noplate.json` | Camera could not read the plate (`noplate`) |
| `03_tollgate_platepic_format.json` | Plate `MH 12 DE 2002` + image in `PlatePic.PicData` |
| `04_tollgate_without_image.json` | Plate `KA01EF3003`, no image |
| `05_get_vehicle.json` | Body for `POST /get_vehicle` |
| `06_manual_vehicle_record.json` | Old Python-style record for `POST /api/anpr/cameras/vehicles` |
| `07_svg_send_test.json` | Body for `POST /api/anpr/svg/send` — ANPR → SVG trip test with an immediate answer |
| `08_svg_vehicle_event_direct.json` | The exact payload the receiver sends to SVG `/api/anpr/vehicle-event` |
| `deviceMaster_yard_in_camera.sql` | Camera rows for `deviceMaster` (camera IP → plant / location / stage) |

Below, `BASE = http://localhost:9999` (use your `server.port`) and the camera IP is
`192.168.1.54` (use a camera IP from your `anpr-plant.yml`, so plant/stage come from the mapping).

> When you test from the same PC, the request comes from `localhost`. Send the
> `X-Camera-IP` header (as below) to say which camera it is — otherwise
> `anpr.camera-events.default-camera-ip` is used. A real camera does not need the header.

---

## 1. Start

```bash
java -jar target/anpr-camera-receiver-2.0.0.jar
# local test folders + DEBUG logs:
java -jar target/anpr-camera-receiver-2.0.0.jar --spring.profiles.active=dev
```

Startup log shows `Camera push : http://<ip>:<port>/NotificationInfo/TollgateInfo`.

## 2. Health

```
GET  {BASE}/actuator/health                       → {"status":"UP", ...}
GET  {BASE}/api/anpr/camera-events/status         → counters + folders
POST {BASE}/api/anpr/camera-events/reset          → clears dedup memory (run before re-testing the same plate)
```

## 3. Camera push — plate + image

```bash
curl -X POST "{BASE}/NotificationInfo/TollgateInfo" ^
     -H "Content-Type: application/json" -H "X-Camera-IP: 192.168.1.54" ^
     --data-binary @test-payloads/01_tollgate_plate_with_image.json
```

Body format (short version — the file has a full base64 image):

```json
{
  "Picture": {
    "Plate":      { "PlateNumber": "RJ14AB1234", "Confidence": 87 },
    "SnapInfo":   { "DeviceID": "2fc476c5-b233-dd7b-ae9c-b0", "SnapTime": "2026-11-21 10:00:01" },
    "VehiclePic": { "Content": "/9j/4AAQSkZJRgABAQ..." }
  }
}
```

Expected response (always, even for duplicates / bad JSON):

```json
{"Result":true,"Code":0,"Message":"Success","code":0,"message":"Success"}
```

Expected on disk:

```
{json-folder}/192.168.1.54/anpr_event_192_168_1_54_20261121_100001_123456.json   ← raw camera JSON
{image-folder}/192.168.1.54/anpr_event_192_168_1_54_20261121_100001_123456.jpg   ← camera image
{vehicle-records.path}/UCC/2026-11-21/RJ14AB1234_YARD_IN_....jpg / .json          ← vehicle record
{vehicle-records.path}/UCC/2026-11-21/records.jsonl                               ← +1 line (goes to central sync)
```

Expected log:

```
[192.168.1.54] ANPR EVENT RECEIVED: Plate: RJ14AB1234 (Conf: 0.87) | Saved JSON: anpr_event_...
[192.168.1.54] [RECORD SAVED] vehicle=RJ14AB1234 plant=UCC stage=YARD_IN conf=0.87 time=2026-11-21T10:00:01 ...
```

## 4. get_vehicle (within 15 seconds of step 3)

```bash
curl -X POST "{BASE}/get_vehicle" -H "Content-Type: application/json" -d "{\"camera_ip\":\"192.168.1.54\"}"
# or in a browser:
{BASE}/get_vehicle?camera_ip=192.168.1.54
```

First call:
```json
{"status":"success","camera_ip":"192.168.1.54","Confidence":87,"PlateNumber":"RJ14AB1234"}
```
Second call (already consumed) or after 15s:
```json
{"status":"not_detected","camera_ip":"192.168.1.54","Confidence":null,"PlateNumber":null}
```

## 5. Duplicate (same file again within 60s)

Same curl as step 3 → ACK, but log says
`[DEDUPLICATION] Same snapshot re-sent ... ignored` and **no** new line in `records.jsonl`.

## 6. noplate

```bash
curl -X POST "{BASE}/NotificationInfo/TollgateInfo" -H "Content-Type: application/json" ^
     -H "X-Camera-IP: 192.168.1.54" --data-binary @test-payloads/02_tollgate_noplate.json
```
→ raw JSON + image saved, log `[ANPR NOTICE] ... could not read the plate`, **no** vehicle record,
`/get_vehicle` → `not_detected`.

## 7. Other formats

| File | Expected record |
|---|---|
| `03_tollgate_platepic_format.json` | `MH12DE2002`, conf `0.92`, time `2026-11-21T10:10:00`, with image |
| `04_tollgate_without_image.json` | `KA01EF3003`, conf `0.75`, `platePicturePath: null` |

## 8. Check saved records

```
GET {BASE}/api/anpr/cameras/vehicles                                   ← today, all plants
GET {BASE}/api/anpr/cameras/vehicles?vehicleNumber=RJ14AB1234&includeImage=true
```

After running `run-tests.bat` once (fresh day), you should see exactly:
`RJ14AB1234` (once), `MH12DE2002`, `KA01EF3003` — and status shows
`received: 5, accepted: 4, duplicates: 1`.

## 9. Real camera

1. Camera web UI → Platform Server → IP = this server, Port = Java `server.port`,
   ANPR Image Interface = `/NotificationInfo/TollgateInfo`.
2. Stop the Python `ANPR_Server.exe`.
3. Drive a vehicle past → `GET {BASE}/api/anpr/camera-events/status` shows the plate under
   `latestEvents`, and the record appears in step 8.

## 10. ANPR → SVG trip creation (Yard-In)

See **[ANPR_FLOW_AND_TESTING.md](ANPR_FLOW_AND_TESTING.md)** — full flow from number plate to trip,
deviceMaster mapping, and test URLs / JSON (Test A camera push, Test B `/api/anpr/svg/send`,
Test C SVG `/api/anpr/vehicle-event` directly, Test D real camera).

## 11. Unit / integration tests

```bash
mvn clean package
```
New tests: `CameraPayloadParserTest` (plate, confidence, time, image order, camera IP rules — same as the
old Python code) and `CameraEventFlowTest` (push → dedup → files → records.jsonl → `/get_vehicle`).
