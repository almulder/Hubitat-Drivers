/*

Copyright 2023 - tomw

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

2.0.0 - almulder - Uses the official UniFi Protect Integration API through the controller.  Volume is set on every paired doorbell's ring settings.  testChime is not available in the official API.
1.4.9 - almulder - processEvent() no longer sends an empty event
1.4.4 - tomw - Support chimes and viewports

*/

metadata
{
    definition(name: "UniFi Protect Chime", namespace: "tomw", author: "tomw", importUrl: "")
    {
        capability "AudioVolume"
        capability "Switch"
        
        command "testChime"
        
        attribute "previousVolume", "number"
    }
}

def processEvent(event)
{
    if(!event)
    {
        return
    }

    def events = []
    if(null != event.volume)
    {
        def isUnmuted = event.volume > 0
        
        events << [name: "mute", value: isUnmuted ? "unmuted" : "muted"]
        events << [name: "volume", value: event.volume]

        events << [name: "switch", value: isUnmuted ? "on" : "off"]
    }
    
    events.each
    {
        sendEvent(it)
    }
}

def volumeDown()
{
    setVolume(currentVolume() - 5)
}

def volumeUp()
{
    setVolume(currentVolume() + 5)
}

def mute()
{
    setVolume(0, true)
}

def unmute()
{
    setVolume(previousVolume())
}

def on()
{
    unmute()
}

def off()
{
    mute()    
}

def setVolume(volume, isMute = false)
{
    if(null == volume) { return }
    
    // bound to [0..100]
    volume = (volume > 100) ? 100 : ((volume < 0) ? 0 : volume)
    
    updateChime([volume: volume])
    
    if(!isMute)
    {
        // we need this for things like unmute()
        sendEvent(name: "previousVolume", value: volume)
    }
}

def currentVolume()
{
    // return 0 if this is 0 or null
    return device.currentValue("volume") ?: 0
}

def previousVolume()
{
    // return 0 if this is 0 or null
    return device.currentValue("previousVolume") ?: 0
}

def updateChime(dataMap)
{
    try
    {
        if(null != dataMap.volume)
        {
            // the official API only has a volume per paired doorbell, so set it on all of them
            def chime = getParent()?.apiGet(getChimesUrlSuffix())
            def rings = (chime?.ringSettings ?: []).collect
            {
                [cameraId: it.cameraId, repeatTimes: it.repeatTimes, ringtoneId: it.ringtoneId, volume: dataMap.volume as int]
            }
            
            if(!rings)
            {
                log.warn "updateChime(): this chime has no paired doorbells, so there is no volume to set"
                return
            }
            
            getParent()?.apiPatch(getChimesUrlSuffix(), [ringSettings: rings])
            sendEvent(name: "volume", value: dataMap.volume)
            sendEvent(name: "mute", value: dataMap.volume > 0 ? "unmuted" : "muted")
            sendEvent(name: "switch", value: dataMap.volume > 0 ? "on" : "off")
        }
    }
    catch (Exception e)
    {
        log.debug "updateChime(${dataMap}) failed: ${e.message}"
    }
}

def testChime()
{
    log.warn "testChime(): playing the chime isn't available in the official UniFi Protect API."
}

def getChimesUrlSuffix()
{
    def id = device.getDeviceNetworkId()?.split('-')?.getAt(0)
    def baseUrlSuffix = "/chimes/" + id
    
    return baseUrlSuffix
}