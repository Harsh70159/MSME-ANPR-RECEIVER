# Postman testing — ANPR → SVG → Yard-In trip

**Flow:** camera / Postman → **ANPR receiver** (`:9999`) → **SVG** `/api/anpr/vehicle-event` (`:8081`)
→ SVG reads camera IP from `deviceMaster` → fills **vehicleNumber, ipAddress, imageBase64** into the
Yard-In payload → existing **`/yardIn` logic (YardInService)** → trip created.

Replace in all requests:
- `10.236.250.50` → your **Yard-In camera IP** (must be in deviceMaster)
- `RJ14AB1234` → a **real vehicle** (in vehicle master, documents valid, no active trip)

Import `ANPR-Java-Receiver.postman_collection.json` (variables: `baseUrl`, `cameraIp`, `svgBaseUrl`, `svgUser`, `svgPassword`).

---

## 0. One-time setup

**a) deviceMaster row** (same DB your SVG uses):
```sql
INSERT INTO devicemaster (conection_type, device_name, device_type, ip_address, plant_code, location_name, location_code, port, remarks, status)
VALUES ('CLIENT', 'YARD IN CAMERA 1', 'Camera', '10.236.250.50', 'NE03', 'YARD-IN', 'YARD_IN', '80', 'ANPR', 'A');
```
(`plant_code` = your plant, `location_name` = the Yard-In stage location your RFID flow uses.)

**b) Start SVG** — check its log: `Tomcat started on port(s): 8081`.
If SVG runs on another port (the shipped application.properties says `server.port=80`), start the receiver with
`--anpr.svg.base-url=http://localhost:<that port>`.

**c) Start ANPR receiver:**
```
mvn clean package
java -jar target/anpr-camera-receiver-2.0.0.jar
```
Startup log must show: `SVG target   : http://localhost:8081/api/anpr/vehicle-event  (enabled=true)`

---

## Postman = same code as the camera

`POST /api/anpr/svg/send` does **not** have its own logic. It turns your body into the camera's JSON
(or takes the camera JSON you paste) and calls the **same** `CameraEventService.handlePush()` →
`CameraEventRecordService.processDetailed()` that a real camera push uses:
same duplicate filter, same raw JSON + image files (`anpr_event_<ip>_<time>.json/.jpg`), same SVG call,
same local record + central sync. The only difference: Postman waits and gets the full result,
the camera gets an immediate ACK.

```
POST http://localhost:9999/api/anpr/svg/send
{ "vehicleNumber": "UP32RN5761", "cameraIp": "10.236.250.205", "imageBase64": "/9j/4AAQ...", "force": true }
```
or paste the camera's own JSON (`{"Picture": {...}}`) with header `X-Camera-IP: 10.236.250.205`.

`"force": true` clears the 60 s duplicate filter and 30 min SVG success guard for that plate first (camera never sends it).
Without it, a repeat within 60 s answers `"outcome": "DUPLICATE"` — exactly what happens to camera repeats.

Answer:
```json
{ "outcome": "ACCEPTED_PLATE", "cameraIp": "10.236.250.205",
  "plate": { "plateNumber": "UP32RN5761", "confidenceScore": 0.9, "pictureTime": "2026-11-23T10:00:00" },
  "rawJsonFile": "C:\\anpr_camera_events\\event_json\\10.236.250.205\\anpr_event_10_236_250_205_....json",
  "image": { "saved": "C:\\anpr_camera_events\\event_images\\10.236.250.205\\anpr_event_....jpg", "bytes": 1965 },
  "svg": { "status": "SUCCESS", "responseMsg": "Trip created successfully", "plantCode": "N205", "stage": "YARD_IN", "imageSent": true, ... },
  "localRecord": { "plantCode": "N205", "plantStage": "YARD_IN", "platePicturePath": "C:\\anpr_vehicle_records\\N205\\...jpg", ... },
  "centralSync": "queued - ...",
  "success": true }
```

## 1. TESTING through Postman

### Step 1 — reset (only when repeating the same vehicle)
```
POST http://localhost:9999/api/anpr/camera-events/reset
```

### Step 2 — hit ANPR (exactly what the camera sends)
```
POST http://localhost:9999/NotificationInfo/TollgateInfo
Headers:  Content-Type: application/json
          X-Camera-IP: 10.236.250.50
```
```json
{
  "Picture": {
    "Plate": { "PlateNumber": "RJ14AB1234", "Confidence": 90 },
    "SnapInfo": { "DeviceID": "postman-test", "SnapTime": "2026-11-21 16:00:00" },
    "VehiclePic": { "Content": "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDABALDA4MChAODQ4SERATGCgaGBYWGDEjJR0oOjM9PDkzODdASFxOQERXRTc4UG1RV19iZ2hnPk1xeXBkeFxlZ2P/2wBDARESEhgVGC8aGi9jQjhCY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2P/wAARCAAIAAgDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDpKKKKAP/Z" }
  }
}
```
Response (camera ACK, immediate):
```json
{"Result":true,"Code":0,"Message":"Success","code":0,"message":"Success"}
```
In the background ANPR now calls SVG → Yard-In.

### Step 3 — see SVG / Yard-In answer
```
GET http://localhost:9999/api/anpr/svg/results
```
Top result when the trip is created:
```json
{ "vehicleNumber": "RJ14AB1234", "cameraIp": "10.236.250.50", "deviceName": "YARD IN CAMERA 1",
  "plantCode": "NE03", "stageLocation": "YARD-IN", "stage": "YARD_IN",
  "url": "http://localhost:8081/api/anpr/vehicle-event",
  "status": "SUCCESS", "responseMsg": "Trip created successfully", "httpStatus": 200, "imageSent": true }
```

### Shortcut — ANPR → SVG with the answer in the same call
```
POST http://localhost:9999/api/anpr/svg/send
Content-Type: application/json
```
```json
{ "vehicleNumber": "RJ14AB1234", "cameraIp": "10.236.250.50", "imageBase64": "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDABALDA4MChAODQ4SERATGCgaGBYWGDEjJR0oOjM9PDkzODdASFxOQERXRTc4UG1RV19iZ2hnPk1xeXBkeFxlZ2P/2wBDARESEhgVGC8aGi9jQjhCY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2P/wAARCAAIAAgDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDpKKKKAP/Z" }
```
Response: `{ "success": true, "svg": { "status": "SUCCESS", "responseMsg": "Trip created successfully", ... } }`

### SVG alone (to check the SVG side without ANPR)
```
POST http://localhost:8081/api/anpr/vehicle-event
Authorization: Basic Auth  →  amazin / <SVG password>
Content-Type: application/json
```
```json
{ "vehicleNumber": "RJ14AB1234", "ipAddress": "10.236.250.50", "imageBase64": "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDABALDA4MChAODQ4SERATGCgaGBYWGDEjJR0oOjM9PDkzODdASFxOQERXRTc4UG1RV19iZ2hnPk1xeXBkeFxlZ2P/2wBDARESEhgVGC8aGi9jQjhCY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2NjY2P/wAARCAAIAAgDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDpKKKKAP/Z",
  "confidenceScore": 0.90, "pictureTime": "2026-11-21T16:00:00" }
```
Response:
```json
{ "vehicleNumber": "RJ14AB1234", "ipAddress": "10.236.250.50", "deviceName": "YARD IN CAMERA 1",
  "plantCode": "NE03", "stageLocation": "YARD-IN", "stage": "YARD_IN",
  "status": "SUCCESS", "responseMsg": "Trip created successfully" }
```
(Use a different vehicle than in Step 2 — otherwise: "Vehicle trip is already active".)

---

## Save + central sync (same in Postman tests and with the real camera)

Every readable plate (Step 2 push **or** \`/api/anpr/svg/send\`) goes through the same steps:

1. **Camera image saved**: \`C:/anpr_camera_events/event_images/<camera ip>/....jpg\`, and the raw camera JSON in \`event_json/<camera ip>/\`.
2. **SVG** \`/api/anpr/vehicle-event\`: deviceMaster → Yard-In → trip. SVG answers with **plantCode + stage** (e.g. N205 / YARD_IN).
3. **Local record**, with the plant/stage from SVG:
   \`\`\`
   C:/anpr_vehicle_records/N205/2026-11-21/
       UP32RN5761_YARD_IN_20261121_173000_123.jpg    ← image
       UP32RN5761_YARD_IN_20261121_173000_123.json   ← record
       records.jsonl                                 ← +1 line
   \`\`\`
4. **Central sync**: every 20 s \`CentralSyncService\` sends new \`records.jsonl\` lines (with the image as base64) to
   \`https://az23lappplmsp02.azurewebsites.net/api/central-service/anpr/stage-image\`.
   Receiver log: \`CENTRAL-SYNC — cycle done, 1 record(s) pushed to central\`. The \`.sync_checkpoint\` file shows how many lines were sent.
   Records central rejects go to \`failed.jsonl\`.

\`/api/anpr/svg/send\` answer now also shows the local record:
\`\`\`json
{ "success": true,
  "svg": { "status": "SUCCESS", "responseMsg": "Trip created successfully", "plantCode": "N205", "stage": "YARD_IN", ... },
  "localRecord": { "vehicleNumber": "UP32RN5761", "plantCode": "N205", "plantStage": "YARD_IN", "cameraIp": "10.236.250.205",
                   "platePicturePath": "C:\\anpr_vehicle_records\\N205\\2026-11-21\\UP32RN5761_YARD_IN_....jpg", ... },
  "centralSync": "queued - CentralSyncService sends records.jsonl to central every anpr.central-sync.interval-ms" }
\`\`\`
Send \`imageBase64\` in the body to test with an image (the image from Step 2 works).
Saved records: \`GET http://localhost:9999/api/anpr/cameras/vehicles?includeImage=true\`

## All stages (one camera per stage)

SVG picks the existing URL from the camera's `devicemaster.location_name`:
YARD-IN → `/api/yardIn`, GATE-IN → `/api/gateIn`, YARD-OUT → `/api/yardOut`, GATE-OUT → `/api/gateOut`,
PACKING-IN → `/api/packingIn`, PACKING-OUT → `/api/packingOut`. Each controller's own business logic runs.
Test a stage in Postman by sending its camera IP:
```
POST http://localhost:9999/api/anpr/svg/send
{ "vehicleNumber": "UP32RN5761", "cameraIp": "<gate-in camera ip>", "imageBase64": "...", "force": true }
```
Answer `svg.stage` = GATE_IN and `svg.rawResponse` contains `"endpoint":"/api/gateIn"`.
Camera rows: `deviceMaster_anpr_cameras.sql`.

## 2. REAL camera

1. CP Plus camera web UI → **Platform Server**:

   | Setting | Value |
   |---|---|
   | Server IP | IP of the PC running the ANPR receiver |
   | Server Port | `9999` |
   | ANPR Image Interface | `/NotificationInfo/TollgateInfo` |
   | Heartbeat Interface | `/NotificationInfo/KeepAlive` |

2. Camera IP must be in deviceMaster (step 0a) with `location_code = YARD_IN`. No `X-Camera-IP` header — the camera's own IP is used.
3. Firewall on the receiver PC: allow port 9999. Stop the old Python `ANPR_Server.exe`.
4. Bring a registered truck in front of the camera. Receiver log:
   ```
   [10.236.250.50] ANPR EVENT RECEIVED: Plate: RJ14AB1234 (Conf: 0.9)
   [SVG] -> POST http://localhost:8081/api/anpr/vehicle-event | vehicle=RJ14AB1234 cameraIp=10.236.250.50 ... image=yes
   [SVG] <- SUCCESS vehicle=RJ14AB1234 : Trip created successfully
   ```
   The camera sends every ~2 s while the truck stands there — only the first read goes to SVG
   (same plate ignored 60 s; after SUCCESS not re-sent for 30 min).
5. Check anytime: `GET http://localhost:9999/api/anpr/svg/results` and `GET http://localhost:9999/api/anpr/camera-events/status`.

---

## 3. Check a camera mapping

```
GET http://localhost:8081/api/anpr/camera-check?ip=10.236.250.205      (Basic Auth amazin / SVG password)
```
Shows the database SVG is connected to, the devicemaster rows for that IP and
`"result": "OK - camera YARD IN CAMERA 1 -> YARD_IN (plant NE03, stageLocation YARD-IN)"`.

## 4. If it is not SUCCESS

| responseMsg | Fix |
|---|---|
| SVG API not found (HTTP 404) | receiver points to an SVG without the new code / wrong port → check "SVG target" line, `--anpr.svg.base-url` |
| SVG not reachable | SVG not running / wrong port |
| SVG rejected the login (HTTP 401) | SVG user/password ≠ `anpr.svg.username/password` in receiver application.yml |
| Camera … is not mapped in deviceMaster | add the row (device_type Camera, status A) in the SVG's DB |
| Stage not defined for camera … | `location_code = 'YARD_IN'` |
| No data found for vehicle | use a real vehicle number |
| Vehicle trip is already active / blacklisted / documents / IB/OB / buffer | normal Yard-In rules (same as RFID) |
| `results` empty after Step 2 | same plate within 60 s → Step 1 reset, or change `SnapTime` |
