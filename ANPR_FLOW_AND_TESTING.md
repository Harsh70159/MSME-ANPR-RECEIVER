# ANPR camera → Yard-In trip — flow & testing

Two services:

| Service | Where | Job |
|---|---|---|
| **anpr-camera-receiver** (this project) | Plant PC / server on the camera network, port `9999` | Receives every camera push, removes repeats, sends the camera data to SVG |
| **MSME--SVG** (eplms-svg-service) | `http://localhost:8081` (local) — Azure after deploying the new SVG | Finds the camera in `deviceMaster`, decides the stage, runs the existing Yard-In flow → trip |

No yml has to be edited. Camera → stage mapping lives in the **`deviceMaster`** table.

---

## 1. What happens when a number plate comes in front of the camera

```
 Truck arrives at Yard-In
        │
        ▼
 ① CP Plus camera reads the plate (it pushes every ~2 s while the truck stands there)
        │  POST http://<receiver-ip>:9999/NotificationInfo/TollgateInfo
        │  { "Picture": { "Plate": { "PlateNumber": "RJ14AB1234", "Confidence": 87 },
        │                 "SnapInfo": { "SnapTime": "..." }, "VehiclePic": { "Content": "<base64 jpeg>" } } }
        ▼
 ② anpr-camera-receiver
        • replies to the camera at once  {"Result":true,"Code":0,...}
        • camera IP = the address the push came from (e.g. 10.236.250.50)
        • plate cleaned: "rj14 ab-1234" → RJ14AB1234;  "noplate"/"UNKNOWN" → ignored
        • repeat filter: same plate from same camera within 60 s → ignored
          (so the 2-second repeats of one truck become ONE event)
        • raw JSON + image saved on disk (event_json/<ip>/, event_images/<ip>/)
        │
        │  POST http://localhost:8081/api/anpr/vehicle-event   (Basic auth amazin)
        │  { "vehicleNumber": "RJ14AB1234", "imageBase64": "<base64 jpeg>",
        │    "ipAddress": "10.236.250.50", "confidenceScore": 0.87, "pictureTime": "2026-11-21T10:00:01" }
        ▼
 ③ SVG  AnprEventService
        • deviceMaster WHERE ip_address = '10.236.250.50' AND device_type = 'Camera' AND status = 'A'
            → plant_code = NE03, location_name = YARD-IN, location_code = YARD_IN
        • stage from location_code:  YARD_IN → Yard-In   (GATE_IN / YARD_OUT / GATE_OUT ready, not enabled yet)
        • builds the SAME payload the RFID/UI flow sends (CommonResponseTrip):
            vehicleNumber = RJ14AB1234          ← camera (dynamic)
            imageBase64   = <camera image>      ← camera (dynamic)
            ipAddress     = 10.236.250.50       ← camera (dynamic)
            plantCode     = NE03                ← deviceMaster.plant_code
            stageLocation = YARD-IN             ← deviceMaster.location_name
            stage         = YARD_IN
        ▼
 ④ Existing YardInService.process()  — unchanged
        • camera event + image saved (StageEventPublisher → SFTP + camera_event_log, with camera IP)
        • vw_docs_status, blacklist, IB/OB count, document check, buffer time
        • trip created via /rest/api/trip
        • answer: {"status":"SUCCESS","responseMsg":"Trip created successfully"}
                  or {"status":"FAILED","responseMsg":"<reason>"}
        ▼
 ⑤ receiver logs the answer and keeps it in GET /api/anpr/svg/results
        • SUCCESS → same plate from same camera is not sent again for 30 min
        • FAILED  → can be tried again on the next detection after 60 s (e.g. after documents are fixed)
        • SVG down → 3 tries, 2 s apart
```

Example receiver log for one truck:
```
[10.236.250.50] ANPR EVENT RECEIVED: Plate: RJ14AB1234 (Conf: 0.87)
[SVG] -> POST http://localhost:8081/api/anpr/vehicle-event | vehicle=RJ14AB1234 cameraIp=10.236.250.50 conf=0.87 image=yes
[SVG] <- SUCCESS vehicle=RJ14AB1234 : Trip created successfully
```
Example SVG log:
```
ANPR event at ... : vehicle=RJ14AB1234 cameraIp=10.236.250.50 conf=0.87 image=2620 chars
ANPR: vehicle RJ14AB1234 | camera 10.236.250.50 (YARD IN CAMERA 1) | plant NE03 | stageLocation YARD-IN | stage YARD_IN
ANPR: vehicle RJ14AB1234 at YARD_IN -> SUCCESS : Trip created successfully
```

### Camera mapping in deviceMaster (one row per camera)

| column | Yard-In camera example | used for |
|---|---|---|
| `device_type` | `Camera` | must be Camera |
| `ip_address` | `10.236.250.50` | camera lookup |
| `status` | `A` | only active cameras |
| `plant_code` | `NE03` | → `plantCode` |
| `location_name` | `YARD-IN` | → `stageLocation` (same convention as RFID / packing) |
| `location_code` | **`YARD_IN`** | → stage. `GATE_IN`, `YARD_OUT`, `GATE_OUT` for the other cameras |
| `device_name` | `YARD IN CAMERA 1` | shown in logs / answers |

SQL: `test-payloads/deviceMaster_yard_in_camera.sql`. 10 cameras or 50 — just one row each.
If `location_code` is empty, `remarks`, `location_name`, `device_name` are checked for words like "YARD IN".
Weighbridge cameras (location `WB01`, no stage) get `FAILED – Stage not defined` and nothing runs.

**Only Yard-In runs now.** Cameras mapped to `GATE_IN`/`YARD_OUT`/`GATE_OUT` get
`SKIPPED – Stage … is not enabled for ANPR yet`. To switch one on later, add it to
`ENABLED_STAGES` in `AnprEventService` (SVG) — routing to GateIn/YardOut/GateOut services is already written.

### One-time setup
1. Deploy the updated **SVG** (new `POST /api/anpr/vehicle-event`).
2. Add / update the Yard-In camera row(s) in `deviceMaster` (SQL above).
3. Run the receiver on the plant PC: `java -jar anpr-camera-receiver-2.0.0.jar`.
4. Camera web UI → Platform Server: IP = receiver PC, Port = `9999`,
   ANPR Image Interface = `/NotificationInfo/TollgateInfo`, Heartbeat = `/NotificationInfo/KeepAlive`.
5. Stop the old Python `ANPR_Server.exe`.

---

## 2. Testing — URLs & JSON

`BASE = http://localhost:9999` (receiver) · `SVG = http://localhost:8081` (local SVG; Azure only after deploying the new SVG) ·
camera IP `10.236.250.50` = **replace with your Yard-In camera IP from deviceMaster** ·
vehicle `RJ14AB1234` = **replace with a real vehicle from your vehicle master** (unknown plates → `FAILED – No data found for vehicle`).

Files: `test-payloads/` — Postman: import `ANPR-Java-Receiver.postman_collection.json`
(folder **"ANPR -> SVG trip (Yard-In)"**, set variables `cameraIp`, `svgBaseUrl`).

### Test A — exactly like the real camera (full flow)
```
POST {BASE}/NotificationInfo/TollgateInfo
Content-Type: application/json
X-Camera-IP: 10.236.250.50          ← only for Postman (real camera: its own IP is used)
```
Body (`01_tollgate_plate_with_image.json`, image shortened here):
```json
{
  "Picture": {
    "Plate":      { "PlateNumber": "RJ14AB1234", "Confidence": 87 },
    "SnapInfo":   { "DeviceID": "2fc476c5-b233-dd7b-ae9c-b0", "SnapTime": "2026-11-21 10:00:01" },
    "VehiclePic": { "Content": "/9j/4AAQSkZJRgABAQ..." }
  }
}
```
Response (immediately): `{"Result":true,"Code":0,"Message":"Success","code":0,"message":"Success"}`

Then see SVG's answer:
```
GET {BASE}/api/anpr/svg/results
```
```json
{ "results": [ { "vehicleNumber": "RJ14AB1234", "cameraIp": "10.236.250.50",
                 "deviceName": "YARD IN CAMERA 1", "plantCode": "NE03", "stageLocation": "YARD-IN", "stage": "YARD_IN",
                 "status": "SUCCESS", "responseMsg": "Trip created successfully", "httpStatus": 200, "imageSent": true } ] }
```
To send the same plate again: `POST {BASE}/api/anpr/camera-events/reset`.

### Test B — receiver → SVG, answer in the same call
```
POST {BASE}/api/anpr/svg/send
Content-Type: application/json
```
```json
{ "vehicleNumber": "RJ14AB1234", "cameraIp": "10.236.250.50", "imageBase64": "/9j/4AAQSkZJRgABAQ..." }
```
Response:
```json
{ "success": true,
  "svg": { "status": "SUCCESS", "responseMsg": "Trip created successfully", "stage": "YARD_IN",
           "plantCode": "NE03", "stageLocation": "YARD-IN", "deviceName": "YARD IN CAMERA 1", ... } }
```

### Test C — SVG directly (without the receiver)
```
POST {SVG}/api/anpr/vehicle-event
Authorization: Basic (amazin / SVG password)
Content-Type: application/json
```
```json
{
  "vehicleNumber": "RJ14AB1234",
  "imageBase64": "/9j/4AAQSkZJRgABAQ...",
  "ipAddress": "10.236.250.50",
  "confidenceScore": 0.87,
  "pictureTime": "2026-11-21T10:00:01"
}
```
Response:
```json
{ "vehicleNumber": "RJ14AB1234", "ipAddress": "10.236.250.50", "deviceName": "YARD IN CAMERA 1",
  "plantCode": "NE03", "stageLocation": "YARD-IN", "stage": "YARD_IN",
  "status": "SUCCESS", "responseMsg": "Trip created successfully" }
```

### Test D — real camera
Drive a registered truck to the Yard-In camera → receiver log shows `[SVG] <- SUCCESS ... Trip created successfully`
→ trip visible in the application. `GET {BASE}/api/anpr/svg/results` shows the same.

### Answers you can get

| status | responseMsg | what to do |
|---|---|---|
| `SUCCESS` | Trip created successfully | – |
| `FAILED` | Camera … is not mapped in deviceMaster | add the camera row (device_type Camera, status A) |
| `FAILED` | Stage not defined for camera … | set `location_code = YARD_IN` |
| `SKIPPED` | Stage GATE_IN is not enabled for ANPR yet | expected for now |
| `FAILED` | No data found for vehicle / Vehicle trip is already active / blacklisted / documents / IB/OB / buffer | normal Yard-In rules (same as RFID) |
| `ERROR` | SVG rejected the login (HTTP 401) | SVG user/password changed → `anpr.svg.password` |
| `ERROR` | SVG not reachable | internet / SVG down (retried 3×) |
| `SKIPPED` (receiver) | already SUCCESS from this camera … | 30-min repeat guard; reset with `/api/anpr/camera-events/reset` |
