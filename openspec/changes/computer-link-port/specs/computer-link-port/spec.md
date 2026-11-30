## ADDED Requirements

### Requirement: Users can customize the listening port for computer connection
Settings › Connect to Computer › Advanced SHALL provides the "Listening Port" editing entrance, allowing the port to be changed to an integer between 1024–65535 (the default 8765 can be restored with one click). Illegal input SHALL is blocked in the dialog box and is not written to the storage.

#### Scenario: Modify the port and take effect immediately
- **WHEN** The computer connection (USB or network either) is open and the user changed the port from 8765 to 9123
- **THEN** The service re-listens on the new port; `connect-computer.sh` is rewritten as forwarding 9123; USB connection information file `mcp-usb.json` is republished (`port`/`api_url`/`forward` are all new ports); the foreground service notification displays 9123

#### Scenario: Did not change port while listening
- **WHEN** The computer connection is turned off and the user changes the port.
- **THEN** Save the settings and rewrite the script according to the new port; next time you open the connection, use the new port to listen directly

#### Scenario: Illegal port rejected
- **WHEN** The user enters 80 or 70000 or non-number in the dialog box
- **THEN** The apply button is unavailable and prompts the range; the settings are not saved.

### Requirement: Port reading is compatible with stock behavior
When not customized, everything SHALL remains as it is: default 8765; has been written into the legal `port` field of `mcp.json` (previously it could only be manually edited) SHALL and continue to read and monitor according to it.

#### Scenario: Custom port in the old configuration file
- **WHEN** `mcp.json` has been written manually in `"port": 9123`
- **THEN** The interface displays 9123 and monitors 9123, which is the same as before the change.
