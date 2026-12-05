-- ═══════════════════════════════════════════════════════════════════════
--  ANPR cameras in devicemaster — one row per camera, any number of cameras.
--  SVG finds the camera by ip_address (+ device_type = 'Camera', status = 'A')
--  and picks the EXISTING URL from location_name (else location_code):
--
--    location_name contains   →  URL called
--    YARD-IN                  →  POST /api/yardIn
--    GATE-IN                  →  POST /api/gateIn
--    YARD-OUT                 →  POST /api/yardOut
--    GATE-OUT                 →  POST /api/gateOut
--    PACKING-IN               →  POST /api/packingIn
--    PACKING-OUT              →  POST /api/packingOut
--
--  CommonResponseTrip gets: vehicleNumber + imageBase64 + ipAddress (camera),
--  plantCode = plant_code, stageLocation = location = location_name.
-- ═══════════════════════════════════════════════════════════════════════

INSERT INTO devicemaster (conection_type, device_name, device_type, ip_address, plant_code, location_name, location_code, port, remarks, status) VALUES
('CLIENT', 'YARD IN CAMERA 1',  'Camera', '10.236.250.205', 'N205', 'YARD-IN',  'YARD_IN',  '80', 'ANPR', 'A'),
('CLIENT', 'GATE IN CAMERA 1',  'Camera', '10.236.250.206', 'N205', 'GATE-IN',  'GATE_IN',  '80', 'ANPR', 'A'),
('CLIENT', 'YARD OUT CAMERA 1', 'Camera', '10.236.250.207', 'N205', 'YARD-OUT', 'YARD_OUT', '80', 'ANPR', 'A'),
('CLIENT', 'GATE OUT CAMERA 1', 'Camera', '10.236.250.208', 'N205', 'GATE-OUT', 'GATE_OUT', '80', 'ANPR', 'A');
-- Change IPs / plant to yours. Already inserted the Yard-In row? Then skip its line.
-- Packing camera example (PackingInService also uses location_name to find the packer):
-- ('CLIENT', 'PACKER 1 IN CAMERA', 'Camera', '10.236.250.209', 'N205', 'PACKING-IN', 'P1', '80', 'ANPR', 'A'),

COMMIT;

SELECT id, device_name, ip_address, plant_code, location_name, location_code, status
FROM devicemaster WHERE device_type = 'Camera' ORDER BY ip_address;
