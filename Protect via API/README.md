# UniFi Protect for Hubitat (official API)

Hubitat drivers for UniFi Protect cameras, doorbells, chimes, lights and viewports, using Ubiquiti's **official UniFi Protect Integration API**.

These are a rewrite of tomw's UniFi Protect drivers (Apache 2.0). The original drivers log in with a username and password and use Protect's private API, which can break whenever UniFi OS changes its login or cookies. These drivers use an API key instead, so there is no login, cookie, CSRF token or login rate limit.

## Requirements

- UniFi Protect 6.0 or later. On 7.4 and later, events and device changes arrive over one live connection. On older versions, events still arrive live and device state is polled every minute.
- A Protect API key: in UniFi OS, go to **Settings > Control Plane > Integrations** and create one.

## Install

1. In Hubitat, open **Drivers code** and add (or replace) all seven drivers in the `Drivers` folder:
   - UniFi Protect Controller
   - UniFi Protect Camera
   - UniFi Protect Doorbell Camera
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
- Full-resolution snapshots with **Take** or **Take Picture**. Doorbell cameras with a package lens (such as the G4 Doorbell Pro, Protect 7.2+) use the **UniFi Protect Doorbell Camera** driver, whose Take Picture keeps the original "Camera lens to use" choice (`main` / `package`).
- Camera status LED on/off
- Floodlight on/off, brightness, motion and `isDark`
- Chime volume. The official API sets volume per paired doorbell, so the driver sets it on all of them.
- Viewport liveview switching

## Not available in the official API

These features from tomw's drivers can't be done through the official API, so they have been removed:

- Camera: Set Recording Mode, and the `isDark` attribute (the API has no darkness or IR information for cameras)
- Chime: Test Chime
- Doorbell: Adjust Chime Type, and the `chimeDuration` attribute

## Upgrading doorbell cameras

If you upgrade from tomw's drivers, your doorbell cameras still use **UniFi Protect Camera**. To get the main/package choice on them, open each doorbell's camera device, change **Type** to **UniFi Protect Doorbell Camera**, and click **Save Device**. Rules and pistons keep working, since the device and its ID don't change.

## Change history

- **2.0.7** Camera and Doorbell Camera: **Snapshot quality** setting (High / Normal, default High) replaces snapshot width and height, which Protect ignores.
- **2.0.6** Snapshots work on cameras that don't support full HD.
- **2.0.5** New **UniFi Protect Doorbell Camera** driver for doorbells with a package lens, with Take Picture main/package. Other cameras' Take Picture has no lens choice; calls that still pass a lens keep working.
- **2.0.4** Restored Take Picture with the main/package lens choice exactly as in the original driver, so existing rules and pistons keep working. (2.0.3 had removed it.)
- **2.0.2** Removed everything the official API can't do: camera Set Recording Mode and `isDark`, chime Test Chime, doorbell Adjust Chime Type and `chimeDuration`.
- **2.0.1** Snapshot file names no longer contain characters Hubitat refuses, such as apostrophes. Fixed a double initialize when the websocket closes.
- **2.0.0** Rewritten for the official UniFi Protect Integration API.
