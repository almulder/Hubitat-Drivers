/*

Copyright 2020 - tomw

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.

-------------------------------------------

Change history:

2.0.3 - almulder - Keep each camera's supportFullHdSnapshot flag so snapshots work on cameras without full HD
2.0.2 - almulder - New camera devices for doorbells with a package lens use the UniFi Protect Doorbell Camera driver
2.0.1 - almulder - Fix double initialize when the websocket closes; ignore non-JSON messages quietly
2.0.0 - almulder - Rewritten for the official UniFi Protect Integration API (API key only, no username/password login).
                   Events arrive as JSON over /v1/subscribe/updates (Protect 7.4+) or /v1/subscribe/events plus polling (older).
                   Official API messages are translated into the same event shapes the child drivers already understood.
1.4.12 - almulder - Avoid login storms (429).  Cookie/CSRF kept in atomicState.
1.4.11 - almulder - Bugfix for login cookie parsing after UniFi OS update (TOKEN + LOCAL_UBIC_AUTH)
1.4.10 - almulder - Optional Protect API key, used by cameras for full-resolution snapshots via the official integration API
1.4.9 - almulder - Bugfix for "MethodPointerExpression is not allowed" save error on newer Hubitat firmware
1.4.7 - tomw - Bugfixes for missing smart detect events
1.4.6 - tomw - Bugfix for UniFi OS 3.2.x
1.4.5 - tomw - Bugfixes for motion on Lights
1.4.4 - tomw - Support chimes and viewports
1.4.1 - tomw - Performance improvements to reduce hub load
1.3.7 - tomw - Support G4 Doorbell Pro
1.3.0 - tomw - Local processing for events
1.2.0 - tomw - Added doorbell LCD message support
1.1.0 - tomw - Added Smart Detect support
1.0.0 - tomw - Initial release

*/

import groovy.transform.Field

metadata
{
    definition(name: "UniFi Protect Controller", namespace: "tomw", author: "tomw", importUrl: "")
    {
        capability "Initialize"
        capability "Refresh"

        command "createChildDevices"
        command "deleteChildDevices"

        attribute "commStatus", "string"
        attribute "protectVersion", "string"
    }
}

preferences
{
    section
    {
        input "controllerIP", "text", title: "UniFi controller IP", required: true
    }
    section
    {
        input "protectApiKey", "password", title: "Protect API key<br>Create one in UniFi OS under Settings > Control Plane > Integrations.", required: true
    }
    section
    {
        input name: "logEnable", type: "bool", title: "Enable debug logging", defaultValue: true
        input name: "logEvents", type: "bool", title: "Log every Protect message (troubleshooting only, very noisy)", defaultValue: false
    }
}

def logDebug(msg)
{
    if (logEnable)
    {
        log.debug(msg)
    }
}

def installed()
{
    initialize()
}

def updated()
{
    initialize()
}

def initialize()
{
    sendEvent(name: "commStatus", value: "unknown")
    try
    {
        unschedule()
        closeEventSocket()

        // clean up state from the old cookie-based driver
        ["cookie", "csrf", "expir", "lastLoginMs", "loginBlockedUntilMs"].each { state.remove(it); atomicState.remove(it) }

        if(!protectApiKey) { throw new Exception("Protect API key is not set") }

        readProtectVersion()
        refresh()

        runIn(3, openEventSocket)

        if(useUpdatesSocket())
        {
            // device and event updates both come over the socket; refresh now and then to catch anything missed
            runEvery30Minutes("refresh")
        }
        else
        {
            // older Protect: only events come over the socket, so poll for device state changes
            runEvery1Minute("refresh")
        }

        sendEvent(name: "commStatus", value: "good")
    }
    catch (Exception e)
    {
        log.error "initialize() failed: ${e.message}"
        sendEvent(name: "commStatus", value: "error")

        reinitialize()
    }
}

//
// Protect version
//

def readProtectVersion()
{
    def ver = apiGet("/meta/info")?.applicationVersion?.toString()
    state.protectVersion = ver
    sendEvent(name: "protectVersion", value: ver ?: "unknown")
    logDebug("UniFi Protect version ${ver}; using ${useUpdatesSocket() ? '/subscribe/updates' : '/subscribe/events + polling'}")
}

def versionAtLeast(int major, int minor)
{
    def parts = (state.protectVersion ?: "0.0").tokenize(".-")
    def maj = parts[0]?.isInteger() ? parts[0].toInteger() : 0
    def min = (parts.size() > 1 && parts[1]?.isInteger()) ? parts[1].toInteger() : 0
    return (maj > major) || (maj == major && min >= minor)
}

def useUpdatesSocket()
{
    return versionAtLeast(7, 4)
}

//
// REST helpers (official integration API)
//

def getBaseURI()
{
    return "https://${controllerIP}"
}

def getIntegrationSuffix()
{
    return "/proxy/protect/integration/v1"
}

def hasApiKey()
{
    return protectApiKey ? true : false
}

def genParamsIntegration(suffix, body = null)
{
    def params =
        [
            uri: getBaseURI() + getIntegrationSuffix() + suffix,
            headers: [ 'X-API-KEY': protectApiKey ],
            ignoreSSLIssues: true,
            timeout: 15
        ]

    if(null != body)
    {
        params['body'] = (body instanceof String) ? body : groovy.json.JsonOutput.toJson(body)
        params['contentType'] = 'application/json'
        params['requestContentType'] = 'application/json'
    }

    return params
}

def httpExec(operation, params)
{
    def result = null

    def httpClosure =
    { resp ->
        result = resp
    }

    switch(operation)
    {
        case "PATCH":
            httpPatch(params, httpClosure)
            break
        case "POST":
            httpPost(params, httpClosure)
            break
        case "GET":
            httpGet(params, httpClosure)
            break
        case "DELETE":
            httpDelete(params, httpClosure)
            break
    }

    return result
}

def httpStatusOf(e)
{
    // non-HTTP exceptions (timeouts, etc.) have no response
    try { return e?.getResponse()?.getStatus()?.toInteger() } catch (Exception ignored) { return null }
}

def apiRequest(operation, suffix, body = null)
{
    try
    {
        return httpExec(operation, genParamsIntegration(suffix, body))
    }
    catch (Exception e)
    {
        def status = httpStatusOf(e)
        def detail = ""
        try { detail = e.getResponse()?.getData()?.toString() ?: "" } catch (Exception ignored) { }

        if(status == 401)
        {
            log.error "Protect rejected the API key (401).  Check the API key in the controller preferences.  (${operation} ${suffix})"
        }
        else if(status == 403)
        {
            log.error "Operation not allowed (403).  Check the API key's permissions.  (${operation} ${suffix} ${body ?: ''}) ${detail}"
        }
        else if(status)
        {
            log.error "Protect API error ${status} (${operation} ${suffix} ${body ?: ''}) ${detail}"
        }

        throw(e)
    }
}

// convenience wrappers used by the child drivers; these return parsed JSON (or a stream for images)
def apiGet(suffix)
{
    return apiRequest("GET", suffix)?.data
}

def apiPatch(suffix, Map body)
{
    return apiRequest("PATCH", suffix, body)?.data
}

def apiPost(suffix, body = null)
{
    return apiRequest("POST", suffix, body ?: [:])?.data
}

//
// "Bootstrap": device lists from the official API, trimmed to what the children use
//

def readBootstrap()
{
    try
    {
        def cameras = apiGet("/cameras") ?: []
        def lights = apiGet("/lights") ?: []
        def chimes = apiGet("/chimes") ?: []
        def viewers = apiGet("/viewers") ?: []
        def liveviews = apiGet("/liveviews") ?: []

        // the official API has no isDoorbell flag: a camera is a doorbell if a chime is paired with it,
        //   its model name says so, or we already have a doorbell child for it
        def doorbellIds = (chimes.collect { it.cameraIds ?: [] }.flatten()) as Set

        def subCameras = cameras.collect
        {
            def isDoorbell = doorbellIds.contains(it.id) ||
                             it.type?.toString()?.toLowerCase()?.contains("doorbell") ||
                             (null != findChildDevice(it.id, "doorbell"))
            def smartTypes = it.featureFlags?.smartDetectTypes ?: []

            [id: it.id, name: it.name, type: it.type, modelKey: it.modelKey, state: it.state,
             ledSettings: it.ledSettings, lcdMessage: it.lcdMessage, typeName: "motion",
             featureFlags: [isDoorbell: isDoorbell,
                            hasSmartDetect: !smartTypes.isEmpty(),
                            smartDetectTypes: smartTypes,
                            hasPackageCamera: it.hasPackageCamera ? true : false,
                            hasLedStatus: it.featureFlags?.hasLedStatus,
                            supportFullHdSnapshot: it.featureFlags?.supportFullHdSnapshot]]
        }

        def subLights = lights.collect
        {
            [id: it.id, name: it.name, type: it.type, modelKey: it.modelKey, state: it.state,
             isLightOn: it.isLightOn, isDark: it.isDark, isPirMotionDetected: it.isPirMotionDetected,
             isLightForceEnabled: it.isLightForceEnabled, lightDeviceSettings: it.lightDeviceSettings,
             lightModeSettings: it.lightModeSettings, typeName: "light"]
        }

        def subChimes = chimes.collect
        {
            [id: it.id, name: it.name, type: it.type, modelKey: it.modelKey, state: it.state,
             cameraIds: it.cameraIds, ringSettings: it.ringSettings, volume: chimeVolume(it.ringSettings), typeName: "chime"]
        }

        def subViewers = viewers.collect
        {
            [id: it.id, name: it.name, type: it.type, modelKey: it.modelKey, state: it.state,
             liveview: it.liveview, typeName: "viewer"]
        }

        def subLiveviews = liveviews.collect { [id: it.id, name: it.name, typeName: "liveview"] }

        def bs = [cameras: subCameras, lights: subLights, chimes: subChimes,
                  viewers: subViewers, liveviews: subLiveviews]
        setBootstrap(bs)

        sendEvent(name: "commStatus", value: "good")
        return bs
    }
    catch (Exception e)
    {
        logDebug("readBootstrap() failed: ${e.message}")
        sendEvent(name: "commStatus", value: "error")
        throw(e)
    }
}

def chimeVolume(ringSettings)
{
    // the official API only has a volume per paired doorbell; report the loudest one
    def vols = (ringSettings ?: []).collect { it.volume }.findAll { null != it }
    return vols ? vols.max() : null
}

def refresh()
{
    def bs = readBootstrap()
    if(!bs) { return }

    def found = 0
    def total = 0

    bs.cameras?.each
    {
        total++
        def ev = [ledSettings: it.ledSettings]
        if(it.featureFlags?.isDoorbell) { ev.lcdMessage = it.lcdMessage }
        if(processEvents(it.id, ev)) { found++ }
    }
    bs.lights?.each
    {
        total++
        if(processEvents(it.id, it.subMap(['isLightOn', 'isDark', 'isPirMotionDetected', 'lightDeviceSettings']))) { found++ }
    }
    bs.chimes?.each
    {
        total++
        if(processEvents(it.id, [volume: it.volume])) { found++ }
    }
    bs.viewers?.each
    {
        total++
        if(processEvents(it.id, [liveview: it.liveview])) { found++ }
    }

    if(state.lastMatchReport != "${found}/${total}")
    {
        state.lastMatchReport = "${found}/${total}"
        logDebug("refresh(): ${found} of ${total} Protect devices have a Hubitat child device")
    }
}

def getBootstrap()
{
    return state.bootstrap
}

def setBootstrap(bootstrap)
{
    state.bootstrap = bootstrap
}

//
// child devices
//

def manageChildDevice(it)
{
    if(!it) { return }

    if((it.name && it.id) && !findChildDevice(it.id, it.typeName))
    {
        // doorbells with a package lens get the driver that offers the main/package choice
        def driverName = ("motion" == it.typeName && it.featureFlags?.hasPackageCamera) ? "UniFi Protect Doorbell Camera" : null
        createChildDevice(it.name, it.id, it.typeName, driverName)
    }

    if((it.name && it.id) && it.featureFlags?.isDoorbell && !findChildDevice(it.id, "doorbell"))
    {
        // special case to create additional device for doorbells
        createChildDevice(it.name, it.id, "doorbell")
    }
}

def createChildDevices()
{
    def bs = readBootstrap()

    bs?.cameras?.each { manageChildDevice(it) }
    bs?.chimes?.each { manageChildDevice(it) }
    bs?.lights?.each { manageChildDevice(it) }
    bs?.viewers?.each { manageChildDevice(it) }

    refresh()
}

def deleteChildDevices()
{
    for(child in getChildDevices())
    {
        deleteChildDevice(child.deviceNetworkId)
    }
}

def processEvents(id, event)
{
    def any = false
    childTypeTranslation()?.keySet()?.each
    {
        def child = findChildDevice(id, it)
        if(child)
        {
            any = true
            child.processEvent(event)
        }
    }
    return any
}

def childName(name, deviceType)
{
    return "${name.toString()}-${deviceType.toString()}"
}

def childDni(id, deviceType)
{
    return "${id.toString()}-${deviceType.toString()}"
}

def findChildDevice(id, deviceType)
{
    return getChildDevice(childDni(id, deviceType))
}

def childTypeTranslation()
{
    // translates the typeName in the bootstrap into driver names (plus 'doorbell' as a special extension for cameras)
    return [ chime: "Chime", doorbell: "Doorbell", light: "Light",
          motion: "Camera", viewer: "Viewer" ]
}

def createChildDevice(name, id, deviceType, driverName = null)
{
    def typeAlias = childTypeTranslation()?.getAt(deviceType)

    try
    {
        if(!typeAlias) { throw new Exception("Unknown device type: ${deviceType}") }

        addChildDevice(driverName ?: ("UniFi Protect " + typeAlias), childDni(id, deviceType), [name: childName(name, deviceType), label: childName(name, deviceType), isComponent: false])
    }
    catch(com.hubitat.app.exception.UnknownDeviceTypeException e)
    {
        if(driverName)
        {
            // Doorbell Camera driver not installed: fall back to the regular camera driver
            createChildDevice(name, id, deviceType)
            return
        }

        log.info "Couldn't create device for ${name}.  Check to make sure this driver is installed: UniFi Protect ${typeAlias}"
    }
    catch (Exception e)
    {
        logDebug("createChildDevice() failed: ${e.message}")
    }
}

//
// websocket
//

def getWssURI()
{
    def path = useUpdatesSocket() ?
        "/subscribe/updates?modelKeys=camera,chime,light,viewer,event" :
        "/subscribe/events"

    return "wss://${controllerIP}" + getIntegrationSuffix() + path
}

def openEventSocket()
{
    try
    {
        interfaces.webSocket.connect(getWssURI(), headers: ['X-API-KEY': protectApiKey], ignoreSSLIssues: true, perMessageDeflate: false)
    }
    catch (Exception e)
    {
        log.error "openEventSocket() failed: ${e.message}"
        sendEvent(name: "commStatus", value: "error")
        reinitialize()
    }
}

def closeEventSocket()
{
    try
    {
        setWasExpectedClose(true)
        pauseExecution(500)
        interfaces.webSocket.close()
    }
    catch (Exception e)
    {
        // swallow errors
    }
}

def webSocketStatus(String message)
{
    logDebug("webSocketStatus: ${message}")

    if(message.startsWith("status: open"))
    {
        sendEvent(name: "commStatus", value: "good")

        state.reconnectDelay = 1
        setWasExpectedClose(false)
        return
    }
    else if(message.startsWith("status: closing"))
    {
        sendEvent(name: "commStatus", value: "no events")
        if(getWasExpectedClose())
        {
            setWasExpectedClose(false)
            return
        }

        reinitialize()
        return
    }
    else if(message.startsWith("failure:"))
    {
        sendEvent(name: "commStatus", value: "error")
        reinitialize()
        return
    }
}

def reinitialize()
{
    // first delay is 2 seconds, doubles every time, upper limit is 600s
    def delayCalc = (state.reconnectDelay ?: 1) * 2
    def reconnectDelay = delayCalc <= 600 ? delayCalc : 600

    state.reconnectDelay = reconnectDelay
    runIn(reconnectDelay, initialize)
}

// atomicState: webSocketStatus() runs in a separate execution and must see the flag immediately
def setWasExpectedClose(wasExpected)
{
    atomicState.wasExpectedClose = wasExpected
}

def getWasExpectedClose()
{
    return atomicState.wasExpectedClose
}

//
// incoming messages
//

// cheap string checks so we only JSON-parse messages that can change something in Hubitat
@Field static final List cameraKeys = ['"ledSettings"', '"lcdMessage"']
@Field static final List lightKeys = ['"isLightOn"', '"isDark"', '"lightDeviceSettings"', '"isPirMotionDetected"']
@Field static final List chimeKeys = ['"ringSettings"']
@Field static final List viewerKeys = ['"liveview"']
@Field static final List eventTypes = ['"motion"', '"ring"', '"smartDetectZone"', '"smartDetectLine"', '"smartDetectLoiterZone"', '"lightMotion"']

def parse(String message)
{
    if(!message) { return }

    def text = message
    if(!text.startsWith("{") && !text.startsWith("["))
    {
        // Hubitat hands binary frames over as hex
        try { text = new String(hubitat.helper.HexUtils.hexStringToByteArray(text), "UTF-8") } catch (Exception e) { return }
        
        // anything that isn't plain JSON (e.g. a leftover private-API packet) is not for us
        if(!text.startsWith("{") && !text.startsWith("[")) { return }
    }

    if(logEvents) { log.debug "protect message: ${text.take(1000)}" }

    if(!worthParsing(text)) { return }

    def msg
    try
    {
        msg = new groovy.json.JsonSlurper().parseText(text)
    }
    catch (Exception e)
    {
        logDebug("couldn't parse message: ${e.message}")
        return
    }

    (msg instanceof List ? msg : [msg]).each { handleMessage(it) }
}

def worthParsing(String text)
{
    if(text.contains('"modelKey":"event"'))   { return eventTypes.any { text.contains('"type":' + it) } }
    if(text.contains('"modelKey":"camera"'))  { return cameraKeys.any { text.contains(it) } }
    if(text.contains('"modelKey":"light"'))   { return lightKeys.any { text.contains(it) } }
    if(text.contains('"modelKey":"chime"'))   { return chimeKeys.any { text.contains(it) } }
    if(text.contains('"modelKey":"viewer"'))  { return viewerKeys.any { text.contains(it) } }
    return false
}

def handleMessage(msg)
{
    def item = msg?.item
    if(!item) { return }

    def msgType = msg.type?.toString()
    def modelKey = item.modelKey?.toString()

    if("event" == modelKey)
    {
        handleProtectEvent(msgType, item)
        return
    }

    if(!["add", "update"].contains(msgType)) { return }

    // bulk updates can carry several ids
    def ids = (item.id instanceof List) ? item.id : [item.id]

    ids.each
    {
        id ->
        def ev = translateDeviceUpdate(modelKey, item)
        if(ev) { processEvents(id, ev) }
    }
}

def translateDeviceUpdate(modelKey, item)
{
    if("camera" == modelKey)
    {
        def camEv = [:]
        if(null != item.ledSettings) { camEv.ledSettings = item.ledSettings }
        if(null != item.lcdMessage) { camEv.lcdMessage = item.lcdMessage }
        return camEv ?: null
    }

    if("light" == modelKey)
    {
        def lightEv = item.subMap(['isLightOn', 'isDark', 'isPirMotionDetected', 'lightDeviceSettings']).findAll { k, v -> null != v }
        return lightEv ?: null
    }

    if("chime" == modelKey)
    {
        def vol = chimeVolume(item.ringSettings)
        return (null != vol) ? [volume: vol] : null
    }

    if("viewer" == modelKey)
    {
        return item.containsKey('liveview') ? [liveview: item.liveview] : null
    }

    return null
}

def handleProtectEvent(msgType, item)
{
    def deviceId = item.device?.toString()
    if(!deviceId) { return }

    def type = item.type?.toString()
    def ended = (null != item.end)

    switch(type)
    {
        case "motion":
            processEvents(deviceId, [isMotionDetected: !ended, eventId: item.id])
            break

        case "smartDetectZone":
        case "smartDetectLine":
        case "smartDetectLoiterZone":
            if(ended)
            {
                processEvents(deviceId, [id: item.id, isSmartDetected: false])
            }
            else if(item.smartDetectTypes)
            {
                processEvents(deviceId, [id: item.id, isSmartDetected: true, smartDetectTypes: item.smartDetectTypes])
            }
            break

        case "ring":
            // only the first message for a ring is a button press
            if("add" == msgType) { processEvents(deviceId, [type: "ring", eventId: item.id]) }
            break

        case "lightMotion":
            if("add" == msgType) { processEvents(deviceId, [isPirMotionDetected: true]) }
            break
    }
}
