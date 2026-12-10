# UniFi Protect for Hubitat (official API)

Hubitat drivers for UniFi Protect cameras, doorbells, chimes, lights and viewports, using Ubiquiti's **official UniFi Protect Integration API**.

These are a rewrite of tomw's UniFi Protect drivers (Apache 2.0). The original drivers log in with a username and password and use Protect's private API, which can break whenever UniFi OS changes its login or cookies. These drivers use an API key instead, so there is no login, cookie, CSRF token or login rate limit.

## Requirements

- UniFi Protect 6.0 or later. On 7.4 and later, events and device changes arrive over one live connection. On older versions, events still arrive live and device state is polled every minute.
- A Protect API key: in UniFi OS, go to **Settings > Control Plane > Integrations** and create one.

## Install

1. In Hubitat, open **Drivers code** and add (or replace) all six drivers in the `Drivers` folder:
   - UniFi Protect Controller
   - UniFi Protect Camera
   - UniFi Protect Doorbell
   - UniFi Protect Chime
   - UniFi Protect Light
   - UniFi Protect Viewer
2. Create a virtual device with the **UniFi Protect Controller** driver. If you're upgrading from tomw's drivers, keep your existing controller device.
3. Enter the controller IP and the API key, then click **Save Preferences**.
4. Click **Create Child Devices**. Existing child devices from tomw's drivers are reused as they are, since the official API uses the same device IDs.

## What works

- Motion and smart detections (person, vehicle, animal, package, face, license plate)
- Doorbell rings, and the doorbell LCD message (set and clear)
- Full-resolution snapshots, including the package camera on Protect 7.2+
- Camera status LED on/off
- Floodlight on/off, brightness, motion and `isDark`
- Chime volume. The official API sets volume per paired doorbell, so the driver sets it on all of them.
- Viewport liveview switching

## Not available in the official API

These commands still exist so rules don't break, but they only log a warning:

- Camera `setRecordingMode`
- Chime `testChime`
- Doorbell `adjustChimeType`

The camera `isDark` attribute is not updated, because the official API has no darkness or IR information for cameras.

## Change history

- **2.0.1** Snapshot file names no longer contain characters Hubitat refuses, such as apostrophes. Fixed a double initialize when the websocket closes.
- **2.0.0** Rewritten for the official UniFi Protect Integration API.
