@echo off
REM ================================================================
REM  ANPR Java receiver - quick test (no camera, no Python needed)
REM  Usage:  run-tests.bat                  (defaults below)
REM          run-tests.bat 9999 10.236.250.50   (2nd value = Yard-In camera IP in deviceMaster)
REM ================================================================
setlocal
set PORT=%1
if "%PORT%"=="" set PORT=9999
set CAM=%2
if "%CAM%"=="" set CAM=10.236.250.50
set BASE=http://localhost:%PORT%
cd /d %~dp0

echo.
echo === 0. Health ===
curl -s %BASE%/actuator/health
echo.

echo.
echo === 1. Reset de-duplication (so the same test plate can be sent again) ===
curl -s -X POST %BASE%/api/anpr/camera-events/reset
echo.

echo.
echo === 2. Camera push: plate + image  (expect Result:true) ===
curl -s -X POST "%BASE%/NotificationInfo/TollgateInfo" -H "Content-Type: application/json" -H "X-Camera-IP: %CAM%" --data-binary @01_tollgate_plate_with_image.json
echo.
timeout /t 1 >nul

echo.
echo === 3. get_vehicle  (expect status:success, PlateNumber:RJ14AB1234, Confidence:87) ===
curl -s -X POST "%BASE%/get_vehicle" -H "Content-Type: application/json" -d "{\"camera_ip\":\"%CAM%\"}"
echo.

echo.
echo === 4. get_vehicle again  (expect status:not_detected - already consumed) ===
curl -s -X POST "%BASE%/get_vehicle" -H "Content-Type: application/json" -d "{\"camera_ip\":\"%CAM%\"}"
echo.

echo.
echo === 5. Same plate again within 60s  (ACK, but ignored as duplicate) ===
curl -s -X POST "%BASE%/NotificationInfo/TollgateInfo" -H "Content-Type: application/json" -H "X-Camera-IP: %CAM%" --data-binary @01_tollgate_plate_with_image.json
echo.

echo.
echo === 6. noplate push  (ACK, raw JSON saved, NO vehicle record) ===
curl -s -X POST "%BASE%/NotificationInfo/TollgateInfo" -H "Content-Type: application/json" -H "X-Camera-IP: %CAM%" --data-binary @02_tollgate_noplate.json
echo.

echo.
echo === 7. PlatePic format + plate with spaces  (saved as MH12DE2002) ===
curl -s -X POST "%BASE%/NotificationInfo/TollgateInfo" -H "Content-Type: application/json" -H "X-Camera-IP: %CAM%" --data-binary @03_tollgate_platepic_format.json
echo.

echo.
echo === 8. Push without image ===
curl -s -X POST "%BASE%/NotificationInfo/TollgateInfo" -H "Content-Type: application/json" -H "X-Camera-IP: %CAM%" --data-binary @04_tollgate_without_image.json
echo.
timeout /t 1 >nul

echo.
echo === 9. Today's saved records  (expect RJ14AB1234 once, MH12DE2002, KA01EF3003) ===
curl -s "%BASE%/api/anpr/cameras/vehicles"
echo.

echo.
echo === 10. Event status  (received / accepted / duplicates + latest event per camera) ===
curl -s "%BASE%/api/anpr/camera-events/status"
echo.
echo === 11. SVG trip results  (expect status SUCCESS "Trip created successfully" for RJ14AB1234, or SVG's FAILED reason) ===
curl -s "%BASE%/api/anpr/svg/results"
echo.
echo.
pause
