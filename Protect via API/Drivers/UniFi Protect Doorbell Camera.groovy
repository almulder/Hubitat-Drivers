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

2.0.7 - almulder - Snapshot quality setting (High / Normal) replaces snapshot width and height, which Protect ignores
2.0.6 - almulder - Snapshots work on cameras without full HD (Protect refused highQuality=true on them)
2.0.5 - almulder - New driver for doorbell cameras with a package lens (e.g. G4 Doorbell Pro).  Same as UniFi Protect Camera, and keeps Take Picture with the "Camera lens to use" main/package choice exactly as the original driver had it.
2.0.4 - almulder - Take Picture with the "Camera lens to use" main/package choice is back exactly as in the original driver (2.0.3 removed it)
2.0.2 - almulder - Removed the setRecordingMode command and the isDark attribute (not available in the official API)
2.0.1 - almulder - Snapshot file names no longer contain apostrophes or other characters Hubitat silently refuses to store
2.0.0 - almulder - Uses the official UniFi Protect Integration API through the controller (API key).  Motion and smart detections come from Protect events; motion clears after 2 minutes if Protect never sends the end.  setRecordingMode is not available in the official API.
1.4.11 - almulder - Full-resolution snapshots through the official integration API when a Protect API key is set on the controller (falls back to the sized snapshot otherwise)
1.4.10 - almulder - Bugfix for person/smart detect events never arriving on newer Protect versions: replaced the detectedAreas filter with per-event-id de-duplication
1.4.9 - almulder - Null-safe camera lookup in checkCamInfo() when bootstrap has no cameras
1.4.8 - tomw - Bugfix for duplicate smart detect events
1.4.7 - tomw - Bugfixes for missing smart detect events
1.4.4 - tomw - Bugfixes for camera event handling
1.4.2 - tomw - Image file handling improvements, including direct viewing in browser from File Manager
1.4.0 - tomw - Store images from 'take' in File Manager
1.3.9 - tomw - Save snapWidth and snapHeight to device data, for use by imageServerApp
1.3.8 - tomw - Add camera LED indicator control (capability Switch)
1.3.7 - tomw - Support G4 Doorbell Pro
1.3.6 - tomw - Improved event handling
1.3.4 - tomw - Added light support and "isDark" attribute on cameras and lights
1.3.2 - tomw - Added command for setting recording mode.  Supported values are always/motion/never.
1.2.1 - tomw - Added configurable snapshot size.  Default size is 640 x 360.
1.1.0 - tomw - Added Smart Detect support (for supported cameras only, must be configured in UniFi Protect controller)
1.0.0 - tomw - Initial release

*/

metadata
{
    definition(name: "UniFi Protect Doorbell Camera", namespace: "tomw", author: "tomw", importUrl: "")
    {
        capability "ImageCapture"
        capability "MotionSensor"
        capability "Switch"
        
        command "on", [[name: "turn on status LED", type:"BOOL", description:"turn on status LED"]]
        command "off", [[name: "turn off status LED", type:"BOOL", description:"turn off status LED"]]
        
        command "clearImages"
        attribute "imageTimestamp", "string"
        
        command "takePicture", [[name: "Camera lens to use", type:"ENUM", constraints: knownLensUrls().keySet()]]
        
        attribute "smartDetectType", "string"
    }
}

preferences
{
    section
    {
        input name: "snapQuality", type: "enum", title: "Snapshot quality<br>(High is the camera's full resolution, 1080p or more; only some models support it, the rest always give 640x360)", options: ["High", "Normal"], defaultValue: "High"
    }
}

def installed()
{
    updated()
}

def updated()
{
    // snapshot width and height were replaced by Snapshot quality
    device.removeSetting("snapWidth")
    device.removeSetting("snapHeight")
    removeDataValue("snapWidth")
    removeDataValue("snapHeight")
}

def uninstalled()
{
    deleteImageFile()
}

def processEvent(event)
{
    if(!event)
    {
        return
    }
    
    removeStaleAttributes()

    if(null != event.isMotionDetected)
    {
        sendEvent(name: "motion", value: event.isMotionDetected ? "active" : "inactive")
        
        if(event.isMotionDetected)
        {
            // safety net in case the "motion ended" message is missed
            runIn(120, "motionTimeout")
        }
        else
        {
            unschedule("motionTimeout")
        }
    }
    
    if(null != event.ledSettings?.isEnabled)
    {
        sendEvent(name: "switch", value: event.ledSettings.isEnabled ? "on" : "off")
    }
    
    if(!hasSmartDetect()) { return }
    
    if(false == event.isSmartDetected)
    {
        smartDetectEvent(null)
        return
    }
    
    if(null != event.smartDetectTypes)
    {
        // Protect sends several updates for the same detection, and newer versions attach
        //   metadata.detectedAreas to all of them (even as an empty list).  Instead of dropping
        //   events that have it, only pass along types we haven't already reported for this event id.
        smartDetectEvent(newSmartDetectTypes(event))
    }
}

def removeStaleAttributes()
{
    // attributes the official API can't provide; clear old values left by earlier driver versions
    if(state.staleRemoved) { return }
    device.deleteCurrentState("isDark")
    state.staleRemoved = true
}

def motionTimeout()
{
    sendEvent(name: "motion", value: "inactive")
}

def smartDetectTimeout()
{
    smartDetectEvent(null)
}

def newSmartDetectTypes(event)
{
    def types = event.smartDetectTypes
    def id = event.id?.toString()
    
    if(!id) { return types }
    
    def alreadySent = (state.smartDetectId == id) ? (state.smartDetectSent ?: []) : []
    def fresh = types.findAll { !alreadySent.contains(it) }
    
    state.smartDetectId = id
    state.smartDetectSent = alreadySent + fresh
    
    return fresh
}

def smartDetectEvent(smartDetectTypes)
{
    if(null == smartDetectTypes)
    {
        // clear event state to default value
        safeSendEvent([name: "smartDetectType", value: "waiting"])
        return
    }
    
    smartDetectTypes.each
    {
        safeSendEvent([name: "smartDetectType", value: it])
    }
    
    if(smartDetectTypes)
    {
        // safety net in case the "detection ended" message is missed
        runIn(120, "smartDetectTimeout")
    }
}

def knownLensUrls()
{
    def urls = 
        [
            "main": "snapshot",
            "package": "package-snapshot"
        ]
    
    return urls
}

def checkCamInfo(ffPath)
{
    if(null != state.getAt(ffPath))
    {
        return state.getAt(ffPath)
    }
    
    def cam = getParent()?.getBootstrap()?.cameras?.find { it.id == getCameraId() }
    if(cam)
    {
        def val = cam.featureFlags?.getAt(ffPath)
        state.putAt(ffPath, val)
        return val
    }
}

def hasSmartDetect()
{
    checkCamInfo("hasSmartDetect")
}

def hasPackageCamera()
{
    checkCamInfo("hasPackageCamera")
}

def takePicture(lens = "main")
{
    try
    {
        if(!knownLensUrls().keySet().contains(lens))
        {
            throw new Exception("\"${lens}\" lens type not supported")
        }
        
        if("package" == lens && !hasPackageCamera())
        {
            throw new Exception("\"${lens}\" lens type not supported")
        }
        
        take(lens)
    }
    catch (Exception e)
    {
        log.warn e.message
        take()
    }
}

def take(lens = "main")
{
    try
    {
        def stream = fetchSnapshot(lens)

        if(stream)
        {
            byte[] imageArr = readStream(stream)

            deleteImageFile(currentImageFile())
            writeImageToFile(imageArr)
            
            sendEvent(name: "image", value: "file:${fileName()}", isStateChange: true)
            sendEvent(name: "imageTimestamp", value: now())
        }
    }
    catch(groovy.lang.MissingMethodException e)
    {
        def errMsg = "take() failed: "
        if(e.message.contains("uploadHubFile"))
        {
            errMsg += "You must update your Hubitat software to at least version 2.3.4.132."
        }
        else
        {
            errMsg += e.message
        }
        
        log.error errMsg        
        return  
    }
    catch (Exception e)
    {
        log.debug "take() failed: ${e.message}"
    }
}

def fetchSnapshot(lens = "main")
{
    // the official API returns a full-resolution image; channel=package needs Protect 7.2+
    // High asks for full resolution, but only on cameras that support it; Protect refuses the request otherwise
    def cam = getParent()?.getBootstrap()?.cameras?.find { it.id == getCameraId() }
    def fullHd = ("Normal" != snapQuality) && (false != cam?.featureFlags?.supportFullHdSnapshot)
    def suffix = "/cameras/${getCameraId()}/snapshot?highQuality=${fullHd}" + ("package" == lens ? "&channel=package" : "")
    return getParent()?.apiRequest("GET", suffix)?.data
}

def readStream(stream)
{
    // available() doesn't always report the whole image, which matters for full-resolution snapshots
    ByteArrayOutputStream outputStream = new ByteArrayOutputStream()
    byte[] buffer = new byte[8192]

    int count
    while((count = stream.read(buffer)) != -1)
    {
        outputStream.write(buffer, 0, count)
    }

    outputStream.close()

    return outputStream.toByteArray()
}

def clearImages()
{
    deleteImageFile()
    sendEvent(name: "image", value: "n/a")
    sendEvent(name: "imageTimestamp", value: "n/a")
}

def on()
{
    updateCamera([ledSettings: [isEnabled: true]])
}

def off()
{
    updateCamera([ledSettings: [isEnabled: false]])
}

def updateCamera(Map data)
{
    try
    {
        getParent()?.apiPatch(getCameraBaseUrl(), data)
    }
    catch (Exception e)
    {
        log.debug "updateCamera(${data}) failed: ${e.message}"
    }
}

def getCameraId()
{
    return device.getDeviceNetworkId()?.split('-')?.getAt(0)
}

def getCameraBaseUrl()
{
    return "/cameras/" + getCameraId()
}

void safeSendEvent(Map event)
{
    if(!event.keySet().containsAll(["name", "value"])) { return }
    
    if(device.currentValue(event.name) == event.value) { return }
    sendEvent(event)
}

//////////////////////////////////////
// File system operations
//////////////////////////////////////

def fileName()
{
    // Hubitat's file storage only accepts plain names, so drop apostrophes and other punctuation
    def raw = [device.getDisplayName() ?: "", device.getDeviceNetworkId()].join("_")
    return raw.replaceAll(/[^A-Za-z0-9._-]/, "_").replaceAll(/_+/, "_") + ".jpg"
}

def writeImageToFile(byte[] image)
{
    if(null == image) { return }
    
    uploadHubFile(fileName(), image)
}

def deleteImageFile(fileName = fileName())
{
    if(invalidImageVals().contains(fileName)) { return }
    
    try
    {
        deleteHubFile(fileName)
    }
    catch (Exception e)
    {
        // e.g. an old file name Hubitat never accepted in the first place
        log.debug "deleteImageFile(${fileName}) skipped: ${e.message}"
    }
}

def currentImageFile()
{
    return device.currentValue("image")?.replace("file:", "")
}

def invalidImageVals()
{
    // "n/a" is the default state after clearImages()
    return [null, "n/a"]
}
