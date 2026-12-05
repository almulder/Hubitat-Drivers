/**
 *  YoLink™ Flex Fob / SmartRemote (Local API Edition)
 *  © 2025 Albert Mulder
 *
 *  1.1.3 - Added to the HPM package. Signal hidden when the Local Hub reports 0 (it has no real signal
 *          reading; it used to show "null dBm" when a report had no signal at all); numberOfButtons is
 *          always sent during setup; a report missing battery/firmware no longer blanks them; the
 *          doubleTap command no longer errors before the first button press.
 *  1.1.2 - Accepts the app's setup calls (extra ServiceSetup arguments, temperatureScale)
 *  1.1.1 - Buttons 1-4 reported as pushed (Hubitat/WebCoRE see them); held on a long press
 *  1.1.0 - Initial driver
 */

def clientVersion() { return "1.1.3" }
def driverName()    { return "YoLink™ Flex Fob / SmartRemote (Local API Edition)" }
def copyright()     { return "<br>© 2025-" + new Date().format("yyyy") + " Albert Mulder. All rights reserved." }

def bold(text) { return "<strong>$text</strong>" }
def redTitle(text) { return '<span style="color:#ff0000">'+text+'</span>'}

preferences {
    section("Settings") {
        input "fobModel", "enum",
            title: bold("Fob Device Model"),
            description: redTitle("Must be set to the correct Fob model for this device to operate correctly."),
            options: ["Flex Fob","On/Off Fob", "Dimmer Fob", "Siren Fob"],
            required: true,
            defaultValue: "Flex Fob"
    }

    section("Logging") {
        input "debug", "bool", title: bold("Enable debug logging"), defaultValue: false
    }

    if (fobModel?.contains("Flex Fob")) {
        section("Flex Fob Options") {
            input "allowRepeat", "enum",
                title: bold("Allow Repetitive Button Presses"),
                description: "Allow pressing or holding of the same button without using a different button first.",
                options:["True", "False"],
                required: true,
                defaultValue: "False"

            input "allowDoubleTap", "enum",
                title: bold("Allow Double-Tap"),
                description: "Allow pressing of the same button within the 'Double-Tap Interval' to be recognized as a Double-Tap event. " +
                    redTitle("Note: Double-tap is a software event, not hardware. When a button is first pressed it will always cause a 'Press' event. Program rules accordingly."),
                options:["True", "False"],
                required: true,
                defaultValue: "False"

            input "tapInterval", "enum",
                title: bold("Double-Tap Interval"),
                description: "Maximum number of seconds between pressing of the same button to be considered as a double-tap if double-tapping is enabled.",
                options:["0", "1", "2", "5"],
                required: true,
                defaultValue: "0"
        }
    }

    if (fobModel?.contains("Dimmer Fob")) {
        section("Dimmer Fob Options") {
            input "allowRepeat", "enum",
                title: bold("Enable Multifunctional 'On' Button"),
                description: "Allow repetitive pressing of the On button to switch dimmer level from current%, to 100%, and back to current%.",
                options:["True", "False"],
                required: true,
                defaultValue: "False"

            input "dimAtOn", "enum",
                title: bold("Dimmed On"),
                description: "Set at previously dimmed level when turned on, otherwise set at 100%.",
                options:["True", "False"],
                required: true,
                defaultValue: "True"

            input "levelChange", "enum",
                title: bold("Amount of Level Change"),
                description: "Amount of level change caused by Up and Down buttons. " + redTitle("Only works if device is bound to a Dimmer device."),
                options:["5", "10", "15", "20", "25"],
                required: true,
                defaultValue: "10"
        }
    }

    section("Driver Details") {
        input title: bold("Driver Version"),
            description: "YoLink™ SmartRemoter / Flex Fob (Local API Edition) v${clientVersion()}${copyright()}",
            type: "paragraph",
            element: "paragraph"
    }
}

metadata {
    definition (name: "YoLink SmartRemoter Device Local", namespace: "almulder", author: "Albert Mulder", singleThreaded: true) {
        capability "Initialize"
        capability "Polling"
        capability "Battery"
        capability "SignalStrength"
        capability "PushableButton"
        capability "SwitchLevel"
        capability "Switch"
        capability "DoubleTapableButton"
        capability "HoldableButton"

        command "reset"
        command "scan"
        command "bind", [[name:"bind",type:"STRING", description:"Device ID (devId) of Dimmer device to be bound to this controller. Use Scan to list dimmers then paste."]]
        command "unbind"
        command "setLevel", [[name:"Brightness Level",type:"NUMBER", description:"Brightness level (0-100)"]]

        attribute "online", "String"
        attribute "devId", "String"
        attribute "driver", "String"
        attribute "firmware", "String"
        attribute "signal", "String"
        attribute "rssi", "Number"
        attribute "lastPoll", "String"
        attribute "lastResponse", "String"
        attribute "fobModel", "String"
        attribute "reportAt", "String"
        attribute "action", "String"
        attribute "beep", "String"
        attribute "defaultLevel", "Number"
    }
}

/* ============================ Setup ============================ */

void setDeviceToken(token) {
    if (token && state.token != token) {
        state.token = token
        logDebug("Device token updated")
    }
}

// Accept the extra connection arguments supplied by the local service.
void ServiceSetup(Hubitat_dni, homeID, devname, devtype, devtoken, devId, Object ... extraArgs) {
    state.my_dni = Hubitat_dni
    state.homeID = homeID
    state.name = devname
    state.type = devtype
    state.token = devtoken
    rememberState("devId", devId)
    rememberState("driver", clientVersion())
    rememberState("fobModel", settings?.fobModel ?: state.fobModel ?: "Flex Fob")
    rememberState("numberOfButtons", 4, null, true)
}

void temperatureScale(String scale) {
    // The parent supplies this preference during setup. The fob has no temperature readings.
}

public def getSetup() {
    def setup = [:]
    setup.put("my_dni", "${state.my_dni}")
    setup.put("homeID", "${state.homeID}")
    setup.put("name", "${state.name}")
    setup.put("type", "${state.type}")
    setup.put("token", "${state.token}")
    setup.put("devId", "${state.devId}")
    return setup
}

public def isSetup() {
    return (state.my_dni && state.homeID && state.name && state.type && state.token && state.devId)
}

def installed() {
    rememberState("driver", clientVersion())
    rememberState("numberOfButtons", 4, null, true)
    log.info "Device Installed. Settings: $settings"
}

def updated() {
    log.info "Device Updated. Settings: $settings"

    rememberState("driver", clientVersion())

    if (fobModel != state.fobModel) {
        logDebug("Switching Fob Model from '${state.fobModel}' to '${fobModel}'")
        if (fobModel == "Dimmer Fob") {
            rememberState("levelChange", 10, "%")
        } else {
            state.remove("levelChange")
        }
    }

    rememberState("doubleTapped", "n/a")
    rememberState("action", " ")

    if (fobModel == "Flex Fob") {
        rememberState("allowDoubleTap", allowDoubleTap)
        if (allowDoubleTap == "True") rememberState("doubleTapped", 0)
    } else {
        rememberState("allowDoubleTap", "False")
    }

    setModel(fobModel)

    if (levelChange != null) rememberState("levelChange", levelChange.toInteger())
}

def initialize() {
    logDebug("initialize() called")
    pollDevice()
}

/* ============================ Polling ============================ */

def poll(force=null) { pollDevice() }

def pollDevice() { pollDeviceInternal() }
def pollDevice(Integer ignored) { pollDeviceInternal() }

private void pollDeviceInternal() {
    rememberState("driver", clientVersion())
    def date = new Date()
    sendEvent(name:"lastPoll", value: date.format("MM/dd/yyyy hh:mm:ss a"), isStateChange:true)
}

/* ============================ Model ============================ */

def setModel(model) {
    rememberState("fobModel", model)
    device.updateSetting("ignoreButton", [value:0, type:"number"])
    device.updateSetting("DoubleButton", [value:0, type:"number"])
    log.info "Fob Model set to ${model}"
}

/* ============================ Local MQTT entry ============================ */

def parse(topic) {
    if (topic?.payload) {
        processStateData(topic.payload)
    } else if (topic instanceof String) {
        processStateData(topic)
    }
}

/* ============================ Button actions ============================ */

def push(button) { pushAction(button, "Pushed ${button}") }

def pushAction(button, func) {
    button = button.toBigDecimal()
    logDebug("Pushed(${button})")
    rememberState("pushed", button, null, true)
    rememberState("action", func, null, true)
    state.lastTap = now()
    state.lastButton = button
}

def hold(button) {
    logDebug("hold(${button})")
    if (state.fobModel == "Flex Fob") {
        rememberState("held", button, null, true)
        rememberState("action", "Held $button", null, true)
    } else {
        log.warn "Button holding is only supported on a Flex Fob"
    }
}

boolean doubleTap(button) {
    if (state.fobModel != "Flex Fob") {
        log.warn "Double-tapping is only supported on a Flex Fob"
        return false
    }
    if (honorTap(button)) {
        logDebug("doubleTap(${button})")
        rememberState("doubleTapped", button, null, true)
        rememberState("action", "DoubleTapped $button", null, true)
        return true
    }
    return false
}

boolean honorTap(button) {
    boolean rc = false
    logDebug("honorTap($button) Double-Tap button = " + settings.DoubleButton)

    def lastTap = (state.lastTap ?: 0) as Long
    def secsPassed = ((now() - lastTap) / 1000)
    def secsDelay = (settings.tapInterval ?: "0").toBigDecimal()
    if ((secsPassed.toBigDecimal() < secsDelay) || (secsDelay == 0)) rc = true

    logDebug("Seconds between last press=$secsPassed, Maximum=$secsDelay, Allow=$rc")
    return rc
}

/* ============================ Dimmer binding + control ============================ */

def on() { logDebug("on() called") }
def off() { logDebug("off() called") }
def setLevel(newlevel) { logDebug("setLevel($newlevel) called") }
def dimmerLevel() { return 0 }
def scan() { logDebug("scan() called") }
def bind(sensorid) { logDebug("bind($sensorid) called") }
def unbind() { logDebug("unbind() called") }
def boundToDevice(err=null) { return false }

/* ============================ MQTT payload handling ============================ */

void processStateData(payload) {
    Map object
    try {
        object = new groovy.json.JsonSlurper().parseText(payload as String) as Map
    } catch (e) {
        logDebug("processStateData: JSON parse failed: ${e?.message}")
        return
    }

    def devId = object?.deviceId
    if (!devId || devId != state.devId) return
    rememberState("online", "true")

    def event = (object.event ?: "").toString().replace("${state.type}.","")
    logDebug("Received Message Type: ${event} for: ${device.displayName}")

    switch(event) {
        case "setSettings":
            def beep = object?.data?.beep
            if (beep != null) rememberState("beep", beep)
            break

        case "StatusChange":
        case "Report":
            def battery = parent.batterylevel(object?.data?.battery)
            def firmware = (object?.data?.version ?: "").toString().toUpperCase()
            def beep = object?.data?.beep
            def rssi = object?.data?.loraInfo?.signal

            if (battery != null) rememberState("battery", battery, "%")
            if (firmware) rememberState("firmware", firmware)
            if (beep != null) rememberState("beep", beep)
            fmtSignal(rssi)

            def keyMask = object?.data?.event?.keyMask?.toString()
            if (!(keyMask in ["1", "2", "4", "8"])) return
            def button = keyMask.toInteger()
            def action = (object?.data?.event?.type ?: "Press").toString()

            logDebug("Parsed: Button=$button, Action=$action, Battery=$battery, Firmware=$firmware, RSSI=$rssi, Model=${state.fobModel}")

            switch(state.fobModel) {
                case "Flex Fob":
                    if (button == 4) button = 3
                    if (button == 8) button = 4

                    def ignoreButton = (settings.ignoreButton ?: 0) as Integer
                    if ((button == ignoreButton) && (allowRepeat != "True")) {
                        logDebug("Button $button ignored (Allow Repeat=False)")
                        state.lastTap = now()
                        state.lastButton = button
                        return
                    }

                    switch(action) {
                        case "Press": pushAction(button, "Pushed $button"); break
                        case "LongPress": hold(button); break
                        default: pushAction(button, "Pushed $button"); break
                    }

                    if (allowRepeat != "True") device.updateSetting("ignoreButton",[value:button,type:"number"])
                    else device.updateSetting("ignoreButton",[value:0,type:"number"])
                    break

                default:
                    pushAction(button, "Pushed $button")
                    break
            }

            break

        default:
            logDebug("Unhandled event '${event}'")
            break
    }
}

/* ============================ Reset / state ============================ */

def reset() {
    logDebug("reset() called")
    state.remove("driver")
    rememberState("driver", clientVersion())

    ["online","firmware","rssi","signal","battery","pushed","held","doubleTapped","action","beep","defaultLevel"].each { state.remove(it) }

    state.lastButton = 0
    pollDevice()
    log.warn "Device reset to default values"
}

def lastResponse(value) {
    sendEvent(name:"lastResponse", value: "$value", isStateChange:true)
}

def rememberState(name, value, unit=null, boolean force=false) {
    if ((state."$name" != value) || force) {
        state."$name" = value
        if (unit == null) sendEvent(name:"$name", value: "$value", isStateChange:true)
        else sendEvent(name:"$name", value: "$value", unit: "$unit", isStateChange:true)
    }
}

def logDebug(msg) { if (settings?.debug == true) log.debug msg }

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
