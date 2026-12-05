# Cloud deployment + testing (receiver and SVG both on cloud)

```
CP Plus camera (plant LAN, Device ID = its own IP)
   │  HTTP POST over internet, port 80
   ▼
ANPR receiver  http://<receiver-app>.azurewebsites.net        (ACK to camera at once)
   │  HTTPS, Basic auth
   ▼
SVG            https://amzmsmed07.azurewebsites.net/api/anpr/vehicle-event
   │  devicemaster(ip_address) → location_name → /api/yardIn | /api/gateIn | /api/yardOut | ...
   ▼
Existing stage logic → camera_event_log, SFTP, trip (amzmsmed05/rest/api/trip) ...
   │
   ▼  answer back → receiver record → central (az23lappplmsp02 .../anpr/stage-image) every 20 s
```

## 1. Deploy
1. **SVG** (amzmsmed07): `YardInService` uses the cloud trip URL (amzmsmed05). In the cloud
   `application.properties`: ONE `spring.datasource.url` only; `serverTimezone=Asia/Kolkata` for IST.
2. **Receiver**: `src/main/resources/application.yml` (this project) → `mvn clean package` → deploy the jar.
   App Service: turn **HTTPS Only OFF** (camera sends HTTP). Linux: `/home/anpr_vehicle_records/`,
   Windows App Service: change to `D:/home/anpr_vehicle_records/`.
3. Central login: `anpr.central-sync.username/password` (was missing → 401). A 401/403 now retries
   instead of moving records to failed.jsonl. Old 401 records: copy the lines of `failed.jsonl`
   back to the end of that day's `records.jsonl`.

## 2. Check before testing
| Check | Expected |
|---|---|
| `GET https://amzmsmed07.azurewebsites.net/api/anpr/camera-check?ip=172.168.1.245` (Basic auth) | `"database": ...`, `"result": "OK - camera ... -> YARD_IN -> POST /api/yardIn"` |
| `GET http://<receiver-app>.azurewebsites.net/actuator/health` | `UP` |
| Receiver startup log | `SVG target : https://amzmsmed07.azurewebsites.net/api/anpr/vehicle-event (enabled=true)` |

If camera-check says "not mapped": the camera row is not in the database shown in `"database"` —
add/update `devicemaster` there (`ip_address='172.168.1.245'`, `device_type='Camera'`, `status='A'`,
`location_name='YARD-IN'`, `plant_code='N205'`).

## 3. Test with Postman (same code as the camera)
```
POST http://<receiver-app>.azurewebsites.net/api/anpr/svg/send
Content-Type: application/json

{ "vehicleNumber": "<valid vehicle, no active trip>", "cameraIp": "172.168.1.245",
  "imageBase64": "<base64 jpeg>", "force": true }
```
Answer: `"svg": {"status":"SUCCESS","responseMsg":"Trip created successfully","stage":"YARD_IN", ...}`,
`"localRecord": {...}`, `"centralSync": "queued ..."`. After ~20-50 s receiver log:
`CENTRAL-SYNC — cycle done, 1 record(s) pushed to central`.

Camera-format test: `POST .../NotificationInfo/TollgateInfo` with header `X-Camera-IP: 172.168.1.245`
and `test-payloads/01_tollgate_plate_with_image.json` → answer at `GET .../api/anpr/svg/results`.

## 4. Camera (ITSAPI page)
| Field | Value |
|---|---|
| Platform Server | `http://<receiver-app>.azurewebsites.net:80` |
| **Device ID** | **`172.168.1.245`** (the camera's own IP = devicemaster.ip_address) |
| Authentication | OFF |
| Heartbeat / ANPR / E-police / Parking interface | unchanged (`/NotificationInfo/...`) |

Camera network settings: **Gateway** (plant router) and **DNS** must be set; plant firewall must allow
the camera out to the internet on port 80.

Check: receiver log `[CAMERA PING] KeepAlive received from ...` every 30 s (shows the plant's public IP —
normal). Then show a plate: `ANPR EVENT RECEIVED` → `[SVG] -> ... cameraIp=172.168.1.245` →
`[SVG] <- SUCCESS ... Trip created successfully`.

If the camera does not accept a hostname in Platform Server, or does not accept an IP in Device ID,
the receiver needs a public IP (Azure VM) / the camera must be identified another way — ask before changing code.

## 5. More cameras
One `devicemaster` row per camera (`location_name` = YARD-IN / GATE-IN / YARD-OUT / GATE-OUT /
PACKING-IN / PACKING-OUT) + in that camera: same Platform Server, Device ID = its IP. No code change.
