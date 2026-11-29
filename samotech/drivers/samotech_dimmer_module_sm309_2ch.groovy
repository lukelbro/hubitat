/*
 * 
 *  Samotech SM309-S-2CH Dimmer Module Driver
 *	
 */


@Field String driverVersion = "v1.03 (29th November 2026)"
@Field boolean debugMode = false

#include BirdsLikeWires.library
import groovy.transform.Field

@Field int reportIntervalMinutes = 1
@Field String deviceMan = "Samotech"
@Field String deviceType = "Dimmer Module"
@Field Integer levelInfoLogDelta = 5
@Field int channelCount = 2
@Field Map<String, String> externalSwitchTypes = ["00": "push_button", "01": "normal_on_off", "02": "three_way"]


metadata {

	definition (name: "$deviceMan $deviceType SM309-S-2CH", namespace: "BirdsLikeWires", author: "Andrew Davison",
		importUrl: "https://raw.githubusercontent.com/birdslikewires/hubitat/main/samotech/drivers/samotech_dimmer_module_sm309_2ch.groovy") {

		capability "Actuator"
		capability "Configuration"
		capability "HealthCheck"
		capability "Refresh"

		attribute "externalSwitchType1", "enum", ["push_button", "normal_on_off", "three_way"]
		attribute "externalSwitchType2", "enum", ["push_button", "normal_on_off", "three_way"]
		attribute "healthStatus", "enum", ["offline", "online"]

		if (debugMode) {
			command "testCommand"
		}

		// Each channel (endpoints 0x01 and 0x02) is exposed as a Generic Component Dimmer child device.
		// Check the Data section of your device for the exact manufacturer and model strings and amend if they differ.
		fingerprint profileId: "0104", endpointId: "01", inClusters: "0000,0003,0004,0005,0006,0008", outClusters: "", manufacturer: "Samotech", model: "SM309-S-2CH", deviceJoinName: "$deviceMan $deviceType SM309-S-2CH"

	}

}


preferences {

	input name: "levelMax1", type: "number", title: "Channel 1 maximum level", description: "Set the maximum brightness level for channel 1 (1-100%).", range: "1..100", defaultValue: 100
	input name: "levelMax2", type: "number", title: "Channel 2 maximum level", description: "Set the maximum brightness level for channel 2 (1-100%).", range: "1..100", defaultValue: 100
	input name: "externalSwitchType1", type: "enum", title: "Channel 1 external switch type", description: "Select the type of physical switch wired to channel 1. Restart the dimmer after changing this.", options: [["00":"Push button"],["01":"Normal on/off"],["02":"Three way"]]
	input name: "externalSwitchType2", type: "enum", title: "Channel 2 external switch type", description: "Select the type of physical switch wired to channel 2. Restart the dimmer after changing this.", options: [["00":"Push button"],["01":"Normal on/off"],["02":"Three way"]]

	input name: "infoLogging", type: "bool", title: "Enable logging", defaultValue: true
	input name: "debugLogging", type: "bool", title: "Enable debug logging", defaultValue: false
	input name: "traceLogging", type: "bool", title: "Enable trace logging", defaultValue: false

}


void testCommand() {

	logging("${device} : Test Command", "info")

}


void configureSpecifics() {
	// Called by main configure() method in BirdsLikeWires.library

	requestBasic()

	// Set device name.
	String deviceModel = getDeviceDataByName('model')
	device.name = "$deviceMan $deviceType $deviceModel"

	// Create children.
	for (int i = 1; i <= channelCount; i++) {
		fetchChild("hubitat", "Generic Component Dimmer", "0$i")
	}

	// Reporting
	int reportIntervalSeconds = reportIntervalMinutes * 60

	ArrayList<String> cmds = []
	for (int i = 1; i <= channelCount; i++) {
		cmds += zigbee.writeAttribute(0x0006, 0x4003, 0x30, 0xFF, [destEndpoint: i])	// If power is lost, return to previous state when re-energised.
		cmds += zigbee.configureReporting(0x0006, 0x0000, 0x10, 0, reportIntervalSeconds, 0x00, [destEndpoint: i])
		cmds += zigbee.configureReporting(0x0008, 0x0000, 0x20, 0, reportIntervalSeconds, 0x01, [destEndpoint: i])
	}
	sendZigbeeCommands(cmds)

}


void updateSpecifics() {
	// Called by updated() method in BirdsLikeWires.library

	ArrayList<String> cmds = []

	for (int i = 1; i <= channelCount; i++) {

		String switchTypeHex = settings."externalSwitchType$i"

		if (switchTypeHex == null) {
			continue	// Not chosen, so leave the device as it is.
		}

		if (!externalSwitchTypes.containsKey(switchTypeHex)) {
			logging("${device} : Channel $i : External Switch Type : Unknown preference value '${switchTypeHex}'. Please choose a switch type in preferences.", "warn")
			continue
		}

		if (device.currentValue("externalSwitchType$i") == externalSwitchTypes[switchTypeHex]) {
			logging("${device} : Channel $i : External Switch Type : Already set to ${externalSwitchTypes[switchTypeHex]}.", "debug")
			continue
		}

		logging("${device} : Channel $i : External Switch Type : Setting to ${externalSwitchTypes[switchTypeHex]} [${switchTypeHex}].", "debug")

		// Per-endpoint attribute, uint8 (0x20). Writing as enum8 (0x30) is rejected with status 0x8D.
		cmds += zigbee.writeAttribute(0x0000, 0x8803, 0x20, zigbee.convertHexToInt(switchTypeHex), [mfgCode: 0x1224, destEndpoint: i])	// external switch type
		cmds += zigbee.readAttribute(0x0000, 0x8803, [mfgCode: 0x1224, destEndpoint: i])

	}

	if (cmds) sendZigbeeCommands(cmds)

}


void ping() {

	logging("${device} : Ping", "info")
	refresh()

}


void refresh() {

	logging("${device} : Refreshing", "debug")

	ArrayList<String> cmds = []
	for (int i = 1; i <= channelCount; i++) {
		cmds += "he rattr 0x${device.deviceNetworkId} 0x0$i 0x0006 0x0000 {}"	// state
		cmds += "he rattr 0x${device.deviceNetworkId} 0x0$i 0x0008 0x0000 {}"	// level
		cmds += zigbee.readAttribute(0x0000, 0x8803, [mfgCode: 0x1224, destEndpoint: i])		// external switch type
	}
	sendZigbeeCommands(cmds)

}


void setChannelLevel(Integer channel, BigDecimal level, BigDecimal duration) {

	// Calculate the allowable level using the channel's maximum level preference.
	Integer maxLevelPercent = (settings."levelMax${channel}" as Integer) ?: 100
	BigDecimal effectivePercentage = (level / 100.0) * maxLevelPercent
	int finalDeviceLevel = Math.round(effectivePercentage).intValue()
	String hexLevel = percentageToHex(finalDeviceLevel)

	BigDecimal safeDuration = duration <= 25 ? (duration*10) : 255
	String hexDuration = Integer.toHexString(safeDuration.intValue()).padLeft(2,'0')

	String pluralisor = duration == 1 ? "" : "s"
	logging("${device} : Channel ${channel} : setLevel : Got level request of '${level}' (${finalDeviceLevel}%) [${hexLevel}] over '${duration}' (${safeDuration} decisecond${pluralisor}) [${hexDuration}].", "debug")

	sendZigbeeCommands(["he cmd 0x${device.deviceNetworkId} 0x0${channel} 0x0008 0x04 {${hexLevel} ${hexDuration} 00}"])

}


void componentSetLevel(com.hubitat.app.ChildDeviceWrapper childDevice, BigDecimal level) {

	componentSetLevel(childDevice, level, 1)

}


void componentSetLevel(com.hubitat.app.ChildDeviceWrapper childDevice, BigDecimal level, BigDecimal duration) {

	logging("componentSetLevel() from $childDevice.deviceNetworkId", "debug")
	setChannelLevel(childDevice.deviceNetworkId.split("-")[1] as Integer, level, duration)

}


void componentStartLevelChange(com.hubitat.app.ChildDeviceWrapper childDevice, String direction) {

	logging("componentStartLevelChange() from $childDevice.deviceNetworkId", "debug")

	// Move with on/off: mode 00 is up, 01 is down, followed by the rate in units per second.
	String mode = direction == "down" ? "01" : "00"
	sendZigbeeCommands(["he cmd 0x${device.deviceNetworkId} 0x${childDevice.deviceNetworkId.split("-")[1]} 0x0008 0x05 {${mode} 40}"])

}


void componentStopLevelChange(com.hubitat.app.ChildDeviceWrapper childDevice) {

	logging("componentStopLevelChange() from $childDevice.deviceNetworkId", "debug")

	String endpoint = childDevice.deviceNetworkId.split("-")[1]
	sendZigbeeCommands([
		"he cmd 0x${device.deviceNetworkId} 0x${endpoint} 0x0008 0x03 {}",
		"he rattr 0x${device.deviceNetworkId} 0x${endpoint} 0x0008 0x0000 {}"
	])

}


void parse(String description) {

	updateHealthStatus()
	checkDriver()

	Map descriptionMap = zigbee.parseDescriptionAsMap(description)

	if (descriptionMap) {

		logging("${device} : Parse : ${descriptionMap}", "debug")
		processMap(descriptionMap)

	} else {

		logging("${device} : Parse : Failed to parse received data. Please report these messages to the developer.", "warn")
		logging("${device} : Parse : ${description}", "error")

	}

}


void processMap(Map map) {

	logging("${device} : processMap() : ${map}", "trace")

	// Work out which channel the message belongs to.
	String endpoint = map.endpoint ?: map.sourceEndpoint ?: "01"
	int channel = zigbee.convertHexToInt(endpoint)
	boolean isChannel = channel >= 1 && channel <= channelCount

	if (map.cluster == "0000" || map.clusterId == "0000") {
		// Basic

		if ((map.command == "01" || map.command == "0A") && map.attrId == "8803" && map.value != null) {
			// External Switch Type

			String switchTypeHex = "${map.value}".padLeft(2, "0").toUpperCase()
			String switchType = externalSwitchTypes[switchTypeHex]

			if (switchType && isChannel) {

				clearRateLimitedLog("externalSwitchTypeRead${endpoint}")

				if (device.currentValue("externalSwitchType${channel}") != switchType) {
					sendEvent(name: "externalSwitchType${channel}", value: switchType)
					logging("${device} : Channel ${channel} : External Switch Type : ${switchType}", "info")
				}

			} else {

				logging("${device} : Endpoint ${endpoint} : External Switch Type : Unknown value '${map.value}'.", "warn")

			}

		} else if (map.command == "01" && map.data?.size() >= 3 && map.data[0] == "03" && map.data[1] == "88") {
			// Read Attribute Response for 0x8803 carrying an error status, such as 0x86 (unsupported attribute).

			logWarnOncePerWindow("externalSwitchTypeRead${endpoint}", "${device} : Endpoint ${endpoint} : External Switch Type : Read failed with status 0x${map.data[2]}.", 60)

		} else if (map.command == "04") {
			// Write Attribute Response

			if (map.data && map.data[0] == "00") {
				logging("${device} : Channel ${channel} : External Switch Type : Accepted by device. Restart the dimmer for the change to take effect.", "warn")
			} else {
				logging("${device} : Channel ${channel} : External Switch Type : Device rejected the change ${map.data}.", "warn")
			}

		} else {

			filterThis(map)

		}

	} else if (map.cluster == "0006" || map.clusterId == "0006") {
		// On/Off

		if (!isChannel) {

			filterThis(map)

		} else if (map.command == "01" || map.command == "0A") {
			// Relay States

			Long lastDigitalCommand = (state."lastDigitalCommand${channel}" ?: 0L) as Long
			boolean isDigital = lastDigitalCommand > 0 && (now() - lastDigitalCommand) < 500
			String eventType = isDigital ? "digital" : "physical"

			com.hubitat.app.ChildDeviceWrapper childDevice = fetchChild("hubitat", "Generic Component Dimmer", "${endpoint}")
			String previousSwitch = "${state."lastReportedSwitchState${channel}" ?: childDevice.currentValue("switch") ?: ""}"
			String newSwitch = map.value == "00" ? "off" : "on"

			if (previousSwitch != newSwitch) {
				childDevice.parse([[name: "switch", value: newSwitch, type: eventType, descriptionText: "${childDevice.displayName} was turned ${newSwitch}"]])
				logging("${device} : Channel ${channel} : Switch : ${newSwitch.capitalize()}", "info")
			}
			state."lastReportedSwitchState${channel}" = newSwitch

		} else if (map.command == "07") {

			processConfigurationResponse(map)

		} else if (map.command == "0B") {
			// Default Response - device is ACKing a command sent from Hubitat, so next state change is digital

			state."lastDigitalCommand${channel}" = now()
			logging("${device} : Channel ${channel} : Digital Command : Acknowledged by device.", "debug")

		} else if (map.command == "00") {

			logging("${device} : Skipped : State Counter Message", "debug")

		} else {

			filterThis(map)

		}

	} else if (map.cluster == "0008" || map.clusterId == "0008") {
		// Level

		if (!isChannel) {

			filterThis(map)

		} else if (map.command == "01" || map.command == "0A") {
			// Reading

			Integer maxLevelPercent = (settings."levelMax${channel}" as Integer) ?: 100
			int currentLevel = hexToPercentage("${map.value}")
			long scaledPercentage = Math.round((currentLevel / maxLevelPercent.toDouble()) * 100.0)
			scaledPercentage = Math.min(100L, Math.max(0L, scaledPercentage))
			scaledPercentage = scaledPercentage >= 98 ? 100 : scaledPercentage

			if (currentLevel > maxLevelPercent) {
				logging("${device} : Channel ${channel} : Over Level : Reported ${currentLevel} is over the configured maximum of ${maxLevelPercent}. Correcting!", "warn")
				setChannelLevel(channel, 100, 0)
			}

			com.hubitat.app.ChildDeviceWrapper childDevice = fetchChild("hubitat", "Generic Component Dimmer", "${endpoint}")
			Object previousLevel = childDevice.currentValue("level")

			// In rocker or three-way mode this firmware appears to switch off by driving the level to 0
			// without always sending an On/Off report. Keep the child's switch state in step, and don't
			// store 0 as the level (Hubitat expects level to be 1-100 while a light is on).
			if (scaledPercentage == 0) {

				if (childDevice.currentValue("switch") != "off") {
					childDevice.parse([[name: "switch", value: "off", type: "physical", descriptionText: "${childDevice.displayName} was turned off"]])
					logging("${device} : Channel ${channel} : Switch : Off (level reported 0)", "info")
				}
				state."lastReportedSwitchState${channel}" = "off"
				state."offViaLevel${channel}" = true
				logging("${device} : Channel ${channel} : Real Level : ${currentLevel}", "debug")
				return

			}

			if (state."offViaLevel${channel}" && childDevice.currentValue("switch") == "off") {
				childDevice.parse([[name: "switch", value: "on", type: "physical", descriptionText: "${childDevice.displayName} was turned on"]])
				logging("${device} : Channel ${channel} : Switch : On (level reported ${scaledPercentage})", "info")
				state."lastReportedSwitchState${channel}" = "on"
			}
			state."offViaLevel${channel}" = false

			if (scaledPercentage != previousLevel) {
				childDevice.parse([[name: "level", value: scaledPercentage, unit: "%", descriptionText: "${childDevice.displayName} level was set to ${scaledPercentage}%"]])
			}
			if (hasSignificantIntegerChange(previousLevel, scaledPercentage, levelInfoLogDelta)) {
				logging("${device} : Channel ${channel} : Level : ${scaledPercentage}", "info")
			}
			logging("${device} : Channel ${channel} : Real Level : ${currentLevel}", "debug")

		} else if (map.command == "0B") {
			// Status

			logging("${device} : Channel ${channel} : Fading", "debug")

		} else {

			filterThis(map)

		}

	} else {

		filterThis(map)

	}

}
