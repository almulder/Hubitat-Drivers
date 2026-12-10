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

2.0.3 - almulder - Removed Take Package Picture again; package snapshots are taken with Take Picture (package) on the camera device, as in the original driver
2.0.1 - almulder - Removed adjustChimeType and the chimeDuration attribute (not available in the official API)
2.0.0 - almulder - Uses the official UniFi Protect Integration API through the controller.  clearNotification shows the NVR's default message.  adjustChimeType is not available in the official API.
1.4.4 - tomw - Added notificationText attribute for doorbells
1.4.3 - tomw - Added adjustChimeType command.  Can be used to disable and enable chimes in automations.
1.3.6 - tomw - Improved event handling
1.3.4 - tomw - Added light support and "isDark" attribute on cameras and lights
1.2.0 - tomw - Added doorbell LCD message support
1.0.0 - tomw - Initial release

*/

metadata
{
    definition(name: "UniFi Protect Doorbell", namespace: "tomw", author: "tomw", importUrl: "")
    {
        capability "Notification"
        capability "PushableButton"
        
        command "push", ["number"]
        command "clearNotification"
        
        attribute "notificationText", "string"
    }
}

def installed()
{
    sendEvent(name: "numberOfButtons", value: 1)
}

def processEvent(event)
{
    if(!event)
    {
        return
    }
    
    // if we have a button push event, register it
    if(event.type == "ring")
    {
        push(1)
    }
    
    removeStaleAttributes()
    
    def events = []
    
    if(null != event.lcdMessage)
    {
        // if there's no value in lcdMessage.text, then assume it's the global default
        events += [name: "notificationText", value: event.lcdMessage?.text ?: "WELCOME"]
    }
    
    events.each { sendEvent(it) }        
}

def push(number = 1)
{
    sendEvent(name: "pushed", value: number, isStateChange: true)
}

def deviceNotification(text)
{
    updateDoorbell([lcdMessage: [type: "CUSTOM_MESSAGE", text: text, resetAt: null]])
}

def clearNotification()
{
    // the official API has no "reset to default" call, so show the NVR's default message
    def defaultText = "WELCOME"
    try
    {
        def nvr = parent?.apiGet("/nvrs")
        if(nvr instanceof List) { nvr = nvr ? nvr[0] : null }
        defaultText = nvr?.doorbellSettings?.defaultMessageText ?: defaultText
    }
    catch (Exception e)
    {
        log.debug "couldn't read the default doorbell message: ${e.message}"
    }
    
    updateDoorbell([lcdMessage: [type: "CUSTOM_MESSAGE", text: defaultText, resetAt: null]])
}

def removeStaleAttributes()
{
    // attributes the official API can't provide, or that 2.0.2 briefly added; clear old values
    if(state.staleRemoved2) { return }
    
    ["chimeDuration", "image", "imageTimestamp"].each { device.deleteCurrentState(it) }
    
    // package snapshot file left by 2.0.2
    def oldFile = [device.getDisplayName() ?: "", device.getDeviceNetworkId(), "package"].join("_").replaceAll(/[^A-Za-z0-9._-]/, "_").replaceAll(/_+/, "_") + ".jpg"
    try { deleteHubFile(oldFile) } catch (Exception e) { }
    
    state.remove("staleRemoved")
    state.staleRemoved2 = true
}

def updateDoorbell(dataMap)
{
    try
    {
        getParent()?.apiPatch(getDoorbellUrlSuffix(), dataMap)
    }
    catch (Exception e)
    {
        log.debug "updateDoorbell(${dataMap}) failed: ${e.message}"
    }
}

def getDoorbellUrlSuffix()
{
    def id = device.getDeviceNetworkId()?.split('-')?.getAt(0)
    def baseUrlSuffix = "/cameras/" + id
    
    return baseUrlSuffix
}
