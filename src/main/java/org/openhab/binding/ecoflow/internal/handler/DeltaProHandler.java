/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.ecoflow.internal.handler;

import static org.openhab.binding.ecoflow.internal.EcoflowBindingConstants.DeltaChannels.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Thing;
import org.openhab.core.types.Command;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Handler for EcoFlow DELTA Pro power stations.
 *
 * @author Danny Baumann - Initial contribution
 */
@NonNullByDefault
public class DeltaProHandler extends AbstractEcoflowHandler {
    private static final int CMD_SET_DELTA_PRO = 32;
    private static final int CMD_ID_USB_OUTPUT = 34;
    private static final int CMD_ID_MAX_CHARGE_SOC = 49;
    private static final int CMD_ID_MIN_DISCHARGE_SOC = 51;
    private static final int CMD_ID_AC_OUTPUT = 66;
    private static final int CMD_ID_AC_CHARGING_POWER = 69;
    private static final int CMD_ID_CAR_OUTPUT = 81;
    private static final int CMD_ID_BACKUP_RESERVE = 94;

    private static final String KEY_BACKUP_RESERVE_SOC = "pd.bppowerSoc";
    private static final String KEY_EMS_F32_SOC = "ems.f32LcdShowSoc";
    private static final String KEY_EMS_LCD_SOC = "ems.lcdShowSoc";

    private static final Map<String, String> TYPE_CODE_TO_PREFIX = Map.of("pdStatus", "pd.", "emsStatus", "ems.",
            "bmsStatus", "bmsMaster.", "bmsMaster", "bmsMaster.", "invStatus", "inv.", "mpptStatus", "mppt.");

    private static final ValueConverter PERCENT_DECIMAL_CONVERTER = value -> new DecimalType(value.getAsNumber());
    private static final ValueConverter PERCENT_DIMMER_CONVERTER = value -> new PercentType(
            Math.clamp(value.getAsInt(), 0, 100));
    private static final ValueConverter SWITCH_CONVERTER = value -> value.getAsInt() != 0 ? OnOffType.ON
            : OnOffType.OFF;

    private static final ValueConverter CHARGER_TYPE_CONVERTER = value -> switch (value.getAsInt()) {
        case 1 -> new StringType("ac");
        case 2 -> new StringType("dc");
        case 3 -> new StringType("solar");
        default -> UnDefType.NULL;
    };

    private static final ValueConverter SOLAR_INPUT_STATE_CONVERTER = value -> switch (value.getAsInt()) {
        case 0 -> new StringType("disabled");
        case 1 -> new StringType("charging");
        case 2 -> new StringType("standby");
        default -> UnDefType.NULL;
    };

    private static final ValueConverter SOLAR_INPUT_TYPE_CONVERTER = value -> switch (value.getAsInt()) {
        case 0 -> new StringType("none");
        case 1 -> new StringType("dc");
        case 2 -> new StringType("solar");
        default -> UnDefType.NULL;
    };

    private static final List<ChannelMapping> MAPPINGS = List.of(
            // Status
            new ChannelMapping("", KEY_EMS_F32_SOC, CHANNEL_ID_BATTERY_SOC, PERCENT_DECIMAL_CONVERTER),
            new ChannelMapping("", "pd.wattsInSum", CHANNEL_ID_INPUT_POWER, 1, Units.WATT),
            new ChannelMapping("", "pd.wattsOutSum", CHANNEL_ID_OUTPUT_POWER, 1, Units.WATT),
            new ChannelMapping("", "ems.chgRemainTime", CHANNEL_ID_REMAINING_CHARGE_TIME, 1, Units.MINUTE),
            new ChannelMapping("", "ems.dsgRemainTime", CHANNEL_ID_REMAINING_DISCHARGE_TIME, 1, Units.MINUTE),
            // Battery
            new ChannelMapping("", "bmsMaster.temp", CHANNEL_ID_BATTERY_TEMPERATURE, 1, SIUnits.CELSIUS),
            new ChannelMapping("", "bmsMaster.vol", CHANNEL_ID_BATTERY_VOLTAGE, 0.001, Units.VOLT),
            new ChannelMapping("", "bmsMaster.amp", CHANNEL_ID_BATTERY_CURRENT, 0.001, Units.AMPERE),
            new ChannelMapping("", "inv.chargerType", CHANNEL_ID_BATTERY_CHARGER_TYPE, CHARGER_TYPE_CONVERTER),
            new ChannelMapping("", "ems.maxChargeSoc", CHANNEL_ID_BATTERY_CHARGE_LIMIT, PERCENT_DIMMER_CONVERTER),
            new ChannelMapping("", "ems.minDsgSoc", CHANNEL_ID_BATTERY_DISCHARGE_LIMIT, PERCENT_DIMMER_CONVERTER),
            new ChannelMapping("", KEY_BACKUP_RESERVE_SOC, CHANNEL_ID_BATTERY_BACKUP_RESERVE, PERCENT_DIMMER_CONVERTER),
            new ChannelMapping("", "pd.watthisconfig", CHANNEL_ID_BATTERY_BACKUP_RESERVE_ENABLED, SWITCH_CONVERTER),
            // AC input
            new ChannelMapping("", "inv.cfgSlowChgWatts", CHANNEL_ID_AC_IN_CHARGING_POWER, 1, Units.WATT),
            new ChannelMapping("", "inv.acInVol", CHANNEL_ID_AC_IN_VOLTAGE, 0.001, Units.VOLT),
            new ChannelMapping("", "inv.acInAmp", CHANNEL_ID_AC_IN_CURRENT, 0.001, Units.AMPERE),
            new ChannelMapping("", "inv.inputWatts", CHANNEL_ID_AC_IN_POWER, 1, Units.WATT),
            new ChannelMapping("", "inv.acInFreq", CHANNEL_ID_AC_IN_FREQUENCY, 1, Units.HERTZ),
            new ChannelMapping("", "pd.chgPowerAc", CHANNEL_ID_AC_IN_ENERGY, 1, Units.WATT_HOUR),
            // AC output
            new ChannelMapping("", "inv.cfgAcEnabled", CHANNEL_ID_AC_OUT_ENABLED, SWITCH_CONVERTER),
            new ChannelMapping("", "inv.cfgAcXboost", CHANNEL_ID_AC_OUT_XBOOST_ENABLED, SWITCH_CONVERTER),
            new ChannelMapping("", "inv.invOutVol", CHANNEL_ID_AC_OUT_VOLTAGE, 0.001, Units.VOLT),
            new ChannelMapping("", "inv.invOutAmp", CHANNEL_ID_AC_OUT_CURRENT, 0.001, Units.AMPERE),
            new ChannelMapping("", "inv.outputWatts", CHANNEL_ID_AC_OUT_POWER, 1, Units.WATT),
            new ChannelMapping("", "inv.invOutFreq", CHANNEL_ID_AC_OUT_FREQUENCY, 1, Units.HERTZ),
            new ChannelMapping("", "inv.outTemp", CHANNEL_ID_AC_OUT_TEMPERATURE, 1, SIUnits.CELSIUS),
            new ChannelMapping("", "pd.dsgPowerAc", CHANNEL_ID_AC_OUT_ENERGY, 1, Units.WATT_HOUR),
            // DC output
            new ChannelMapping("", "pd.dcOutState", CHANNEL_ID_USB_OUT_ENABLED, SWITCH_CONVERTER),
            new ChannelMapping("", "mppt.carState", CHANNEL_ID_12V_OUT_ENABLED, SWITCH_CONVERTER),
            new ChannelMapping("", "pd.usb1Watts", CHANNEL_ID_USB1_OUTPUT_POWER, 1, Units.WATT),
            new ChannelMapping("", "pd.usb2Watts", CHANNEL_ID_USB2_OUTPUT_POWER, 1, Units.WATT),
            new ChannelMapping("", "pd.qcUsb1Watts", CHANNEL_ID_QCUSB1_OUTPUT_POWER, 1, Units.WATT),
            new ChannelMapping("", "pd.qcUsb2Watts", CHANNEL_ID_QCUSB2_OUTPUT_POWER, 1, Units.WATT),
            new ChannelMapping("", "pd.typec1Watts", CHANNEL_ID_USBC1_OUTPUT_POWER, 1, Units.WATT),
            new ChannelMapping("", "pd.typec2Watts", CHANNEL_ID_USBC2_OUTPUT_POWER, 1, Units.WATT),
            new ChannelMapping("", "mppt.carOutVol", CHANNEL_ID_12V_OUT_VOLTAGE, 0.1, Units.VOLT),
            new ChannelMapping("", "mppt.carOutAmp", CHANNEL_ID_12V_OUT_CURRENT, 0.01, Units.AMPERE),
            new ChannelMapping("", "mppt.carOutWatts", CHANNEL_ID_12V_OUT_POWER, 0.1, Units.WATT),
            new ChannelMapping("", "pd.dsgPowerDc", CHANNEL_ID_DC_OUT_ENERGY, 1, Units.WATT_HOUR),
            // Solar
            new ChannelMapping("", "mppt.inVol", CHANNEL_ID_PV_IN_VOLTAGE, 0.1, Units.VOLT),
            new ChannelMapping("", "mppt.inAmp", CHANNEL_ID_PV_IN_CURRENT, 0.01, Units.AMPERE),
            new ChannelMapping("", "mppt.inWatts", CHANNEL_ID_PV_IN_POWER, 0.1, Units.WATT),
            new ChannelMapping("", "mppt.chgState", CHANNEL_ID_PV_IN_STATE, SOLAR_INPUT_STATE_CONVERTER),
            new ChannelMapping("", "mppt.chgType", CHANNEL_ID_PV_IN_TYPE, SOLAR_INPUT_TYPE_CONVERTER),
            new ChannelMapping("", "pd.chgSunPower", CHANNEL_ID_SOLAR_ENERGY, 1, Units.WATT_HOUR));

    private int nextControlId = 1;
    private int lastKnownBackupReserveSoc = 50;
    private boolean hasPreciseSoc = false;

    public DeltaProHandler(Thing thing) {
        super(thing, MAPPINGS);
    }

    @Override
    protected Optional<String> extractGroupKeyFromMqttMessage(JsonObject payload) {
        return Optional.of("");
    }

    @Override
    protected @Nullable JsonObject extractParamsFromQuotaMessage(JsonObject payload) {
        JsonObject params = payload.getAsJsonObject("params");
        if (params == null) {
            return null;
        }
        // DELTA Pro MQTT quota messages normally carry already-prefixed keys (e.g. "pd.bppowerSoc").
        // If a firmware/gateway reports unprefixed keys alongside a typeCode, normalize them.
        JsonElement typeCodeEl = payload.get("typeCode");
        if (typeCodeEl != null && typeCodeEl.isJsonPrimitive()) {
            String prefix = TYPE_CODE_TO_PREFIX.get(typeCodeEl.getAsString());
            if (prefix != null && params.keySet().stream().noneMatch(k -> k.contains("."))) {
                JsonObject prefixed = new JsonObject();
                for (Map.Entry<String, JsonElement> entry : params.entrySet()) {
                    prefixed.add(prefix + entry.getKey(), entry.getValue());
                }
                return prefixed;
            }
        }
        return params;
    }

    @Override
    protected void updateStatesFromJson(JsonObject json, Map<String, ChannelMapping> mappings) {
        JsonElement backupReserve = json.get(KEY_BACKUP_RESERVE_SOC);
        if (backupReserve != null && backupReserve.isJsonPrimitive()) {
            lastKnownBackupReserveSoc = Math.clamp(backupReserve.getAsInt(), 0, 100);
        }

        JsonElement preciseSoc = json.get(KEY_EMS_F32_SOC);
        if (preciseSoc != null && preciseSoc.isJsonPrimitive()) {
            hasPreciseSoc = true;
        }

        super.updateStatesFromJson(json, mappings);

        if (!hasPreciseSoc) {
            JsonElement lcdSoc = json.get(KEY_EMS_LCD_SOC);
            if (lcdSoc != null && lcdSoc.isJsonPrimitive()) {
                updateState(CHANNEL_ID_BATTERY_SOC, PERCENT_DECIMAL_CONVERTER.convertValue(lcdSoc));
            }
        }
    }

    @Override
    protected Optional<JsonObject> convertCommand(String channelId, Command command) {
        if (CHANNEL_ID_USB_OUT_ENABLED.equals(channelId) && command instanceof OnOffType onOff) {
            return Optional.of(createSwitchRequest(CMD_ID_USB_OUTPUT, onOff));
        } else if (CHANNEL_ID_12V_OUT_ENABLED.equals(channelId) && command instanceof OnOffType onOff) {
            return Optional.of(createSwitchRequest(CMD_ID_CAR_OUTPUT, onOff));
        } else if (CHANNEL_ID_AC_OUT_ENABLED.equals(channelId) && command instanceof OnOffType onOff) {
            return Optional.of(createSwitchRequest(CMD_ID_AC_OUTPUT, onOff));
        } else if (CHANNEL_ID_AC_OUT_XBOOST_ENABLED.equals(channelId) && command instanceof OnOffType onOff) {
            JsonObject params = new JsonObject();
            params.addProperty("xboost", onOff == OnOffType.ON ? 1 : 0);
            return Optional.of(createControlRequest(CMD_ID_AC_OUTPUT, params));
        } else if (CHANNEL_ID_AC_IN_CHARGING_POWER.equals(channelId)) {
            final int targetPower;
            if (command instanceof QuantityType<?> quantity) {
                QuantityType<?> valueInWatts = quantity.toUnit(Units.WATT);
                if (valueInWatts == null) {
                    return Optional.empty();
                }
                targetPower = valueInWatts.intValue();
            } else if (command instanceof DecimalType decimal) {
                targetPower = decimal.intValue();
            } else {
                return Optional.empty();
            }
            JsonObject params = new JsonObject();
            params.addProperty("slowChgPower", targetPower);
            return Optional.of(createControlRequest(CMD_ID_AC_CHARGING_POWER, params));
        } else if (CHANNEL_ID_BATTERY_CHARGE_LIMIT.equals(channelId) && command instanceof DecimalType value) {
            JsonObject params = new JsonObject();
            params.addProperty("maxChgSoc", Math.clamp(Math.round(value.floatValue()), 0, 100));
            return Optional.of(createControlRequest(CMD_ID_MAX_CHARGE_SOC, params));
        } else if (CHANNEL_ID_BATTERY_DISCHARGE_LIMIT.equals(channelId) && command instanceof DecimalType value) {
            JsonObject params = new JsonObject();
            params.addProperty("minDsgSoc", Math.clamp(Math.round(value.floatValue()), 0, 100));
            return Optional.of(createControlRequest(CMD_ID_MIN_DISCHARGE_SOC, params));
        } else if (CHANNEL_ID_BATTERY_BACKUP_RESERVE.equals(channelId) && command instanceof DecimalType value) {
            int clampedValue = Math.clamp(Math.round(value.floatValue()), 0, 100);
            lastKnownBackupReserveSoc = clampedValue;
            return Optional.of(createBackupReserveRequest(true, clampedValue));
        } else if (CHANNEL_ID_BATTERY_BACKUP_RESERVE_ENABLED.equals(channelId) && command instanceof OnOffType onOff) {
            return Optional.of(createBackupReserveRequest(onOff == OnOffType.ON, lastKnownBackupReserveSoc));
        }
        return Optional.empty();
    }

    private JsonObject createBackupReserveRequest(boolean enabled, int backupReserveSoc) {
        JsonObject params = new JsonObject();
        params.addProperty("isConfig", enabled ? 1 : 0);
        params.addProperty("bpPowerSoc", backupReserveSoc);
        params.addProperty("minDsgSoc", 0);
        params.addProperty("maxChgSoc", 0);
        return createControlRequest(CMD_ID_BACKUP_RESERVE, params);
    }

    private JsonObject createSwitchRequest(int cmdId, OnOffType onOff) {
        JsonObject params = new JsonObject();
        params.addProperty("enabled", onOff == OnOffType.ON ? 1 : 0);
        return createControlRequest(cmdId, params);
    }

    private JsonObject createControlRequest(int cmdId, JsonObject params) {
        params.addProperty("cmdSet", CMD_SET_DELTA_PRO);
        params.addProperty("id", cmdId);

        JsonObject result = new JsonObject();
        result.add("params", params);
        result.addProperty("id", nextControlId++);
        result.addProperty("version", "1.0");
        return result;
    }
}
