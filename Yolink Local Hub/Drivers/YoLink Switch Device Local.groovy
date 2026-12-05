/**
 *  YoLink™ Switch / Relay (Local API Edition)
 *  © 2025 Albert Mulder
 *
 *  1.1.7 - Added to the HPM package. Signal hidden when the Local Hub reports 0 (it has no real signal
 *          reading); client secret no longer kept in device state; malformed MQTT payloads are ignored.
 *  1.1.6 - Fix setup errors and preserve relay configuration during reset
 *  1.1.5 - WebCoRE-safe: never force switch=unknown on transient disconnects
 *  1.1.4 - Helper for rapid on/off from Hubitat: waits and rechecks if the command was sent
 *  1.1.2 - Debug logging turns on/off correctly
 *  1.1.0 - Initial working driver
 */

import groovy.json.JsonSlurper

def clientVersion() { return "1.1.7" }
def copyright() { return "<br>© 2025-" + new Date().format("yyyy") + " Albert Mulder. All rights reserved." }
def driverName() { return "YoLink™ Switch (Local API Edition)" }

/* ============================ Preferences ============================ */

preferences {
    input name: "info",
          type: "paragraph",
          title: "Driver Info",
          description: """<b>Driver:</b> ${driverName()}<br>
                          <b>Version:</b> v${clientVersion()}<br>
                          <b>Temperature Scale:</b> ${activeScale()}<br>
                          <b>Date/Time Format:</b> ${activeFmt()}<br>
                          <br>${copyright()}"""
    input name: "debug", type: "bool", title: "Enable debug logging", defaultValue: false
}

/* ============================== Metadata ============================= */

metadata {
    definition(name: "YoLink Switch Device Local", namespace: "almulder", author: "Albert Mulder", singleThreaded: true) {
        capability "Polling"
        capability "RelaySwitch"
        capability "Switch"
        capability "SignalStrength"

        command "reset"
        command "on"
        command "off"

        attribute "online", "String"
        attribute "devId", "String"
        attribute "firmware", "String"
        attribute "signal", "String"
        attribute "lastPoll", "String"
        attribute "lastResponse", "String"
        attribute "delay_on", "String"
        attribute "delay_off", "String"
        attribute "power", "String"
        attribute "watt", "String"
        attribute "time", "String"
        attribute "tzone", "String"
    }
}

/* ============================ Setup ============================ */

void setDeviceToken(token) {
    if (token && state.token != token) {
        logDebug("Device token updated")
        state.token = token
    }
}

// clientId/clientSecret are accepted for compatibility with the app's call but not stored:
// only the MQTT Listener needs them.
void ServiceSetup(Hubitat_dni, subnetId, devname, devtype, devtoken, devId, localHubIP=null, clientId=null, clientSecret=null) {
    state.my_dni     = Hubitat_dni
    state.subnetId   = subnetId
    state.name       = devname
    state.type       = devtype
    state.token      = devtoken
    state.devId      = devId
    state.localHubIP = localHubIP
    state.remove("clientId")
    state.remove("clientSecret")
    rememberState("devId", devId)
    reset()
}

void temperatureScale(String scale) {
    // Accept the parent app's setup call. This driver reports no temperatures.
}

/* ============================ Lifecycle ============================ */

def installed() {
    state.driverVersion = clientVersion()
}

def updated() {
    state.driverVersion = clientVersion()
}

/* ============================ Polling ============================ */

def poll(force=null) {
    def nowMs = now()
    def minInterval = 10000

    if (force) state.lastPoll = nowMs - minInterval
    if (state.lastPoll && nowMs - state.lastPoll < minInterval) return

    pollDevice()
    state.lastPoll = now()
}

def pollDevice(delay=1) {
    runIn(delay, getDevicestate)
    sendEvent(name:"lastPoll", value: nowFmt(), isStateChange:true)
}

/* ============================ Commands ============================ */

def on()  { setSwitch("open") }
def off() { setSwitch("close") }

/* ============================ Device State ============================ */

def getDevicestate() {
    try {
        def request = [
            method: "${state.type}.getState",
            targetDevice: state.devId,
            token: state.token
        ]

        def object = parent.pollAPI(request, state.name, state.type)
        if (!object) return

        if (successful(object)) {
            parseDevice(object)
            rememberState("online", "true")
            lastResponse("Success")
        } else {
            handleConnectionIssue(object)
        }
    } catch (e) {
        handleConnectionIssue(null)
    }
}

def parseDevice(object) {
    def swState = parent.relayState(object.data.state)
    if (swState && swState != "unknown") {
        rememberState("switch", swState)
    }

    rememberState("delay_on", object.data?.delay?.on)
    rememberState("delay_off", object.data?.delay?.off)
    rememberState("power", object.data?.power)
    rememberState("watt", object.data?.watt)
    rememberState("firmware", object.data?.version?.toUpperCase())
    rememberState("time", object.data?.time)
    rememberState("tzone", object.data?.tz)

    fmtSignal(object.data?.loraInfo?.signal)
}

/* ============================ Events ============================ */

def parse(topic) {
    processStateData(topic?.payload)
}

def processStateData(payload) {
    if (!payload) return
    def object
    try {
        object = new JsonSlurper().parseText(payload.toString())
    } catch (e) {
        logDebug("processStateData: JSON parse failed: ${e?.message}")
        return
    }
    if (object?.deviceId != state.devId &&
        object?.data?.deviceId != state.devId &&
        object?.targetDevice != state.devId) return

    def event = object.event?.toString()?.tokenize('.')?.last()

    if (event in ["StatusChange","setState","Report","getState"]) {
        def swState = parent.relayState(object?.data?.state)
        if (swState && swState != "unknown") {
            rememberState("switch", swState)
        }
        fmtSignal(object?.data?.loraInfo?.signal)
        rememberState("online", "true")
    }
}

/* ============================ Switch Setter ============================ */

def setSwitch(setState) {
    try {
        def request = [
            method: "${state.type}.setState",
            targetDevice: state.devId,
            token: state.token,
            params: [state: setState]
        ]

        def object = parent.pollAPI(request, state.name, state.type)
        if (!object) return

        if (successful(object)) {
            def swState = parent.relayState(object.data.state)
            rememberState("switch", swState)
            fmtSignal(object?.data?.loraInfo?.signal)
            rememberState("online", "true")
            lastResponse("Switch ${swState}")
        } else {
            handleConnectionIssue(object)
            runIn(2, pollDevice)
        }
    } catch (e) {
        handleConnectionIssue(null)
        runIn(2, pollDevice)
    }
}

/* ============================ Connectivity Handling ============================ */

def handleConnectionIssue(object) {
    rememberState("online", "false")
    lastResponse("Transient unreachable")
    logDebug("Connectivity issue — switch state preserved")
}

/* ============================ Utilities ============================ */

def successful(object) {
    object?.code == "000000"
}

def rememberState(name,value,unit=null) {
    if (value == null) return
    if (state[name] != value) {
        state[name] = value
        if (unit) {
            sendEvent(name:name, value:value.toString(), unit:unit, isStateChange:true)
        } else {
            sendEvent(name:name, value:value.toString(), isStateChange:true)
        }
    }
}

def lastResponse(value) {
    sendEvent(name:"lastResponse", value:value, isStateChange:true)
}

def logDebug(msg) {
    if (settings?.debug) log.debug msg
}

// The Local Hub reports loraInfo.signal as 0 (only the YoLink cloud has real values), so a 0 is treated
// as "no reading": rssi/signal are removed instead of showing a misleading "0 dBm".
def fmtSignal(rssi) {
    Integer v = null
    try { v = (rssi == null) ? null : (rssi as BigDecimal).intValue() } catch (ignored) { }
    if (v == null) return
    if (v == 0) {
        ["rssi", "signal"].each { a ->
            state.remove(a)
            if (device.currentValue(a) != null) device.deleteCurrentState(a)
        }
        return
    }
    rememberState("rssi", v)
    rememberState("signal", "${v} dBm")
}

def reset() {
    // Force a fresh poll while retaining relay configuration and cached state.
    poll(true)
}

private String activeScale() { parent?.temperatureScale() ?: "C" }
private String activeFmt()   { parent?.getDateTimeFormat() ?: "MM/dd/yyyy hh:mm:ss a" }
private String nowFmt()      { new Date().format(activeFmt(), location?.timeZone) }
