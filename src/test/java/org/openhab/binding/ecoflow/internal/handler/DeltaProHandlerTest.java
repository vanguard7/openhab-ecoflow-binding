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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.ecoflow.internal.EcoflowBindingConstants.DeltaChannels.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.openhab.binding.ecoflow.internal.api.EcoflowApi;
import org.openhab.binding.ecoflow.internal.api.dto.response.DeviceListResponseEntry;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.State;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Unit tests for {@link DeltaProHandler}.
 *
 * @author Danny Baumann - Initial contribution
 */
@NonNullByDefault
class DeltaProHandlerTest {
    private static final String SERIAL = "DCABZ1234567890";

    private EcoflowApi api = mock(EcoflowApi.class);
    private EcoflowApiHandler apiHandler = mock(EcoflowApiHandler.class);
    private ThingUID thingUID = new ThingUID("ecoflow", "delta-pro", SERIAL);
    private List<Runnable> submittedTasks = Collections.synchronizedList(new ArrayList<>());
    private Map<String, List<State>> states = new HashMap<>();
    private volatile ThingStatusInfo statusInfo = new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE,
            null);
    private DeltaProHandler handler = createHandler();

    private DeltaProHandler createHandler() {
        api = mock(EcoflowApi.class);
        apiHandler = mock(EcoflowApiHandler.class);
        submittedTasks = Collections.synchronizedList(new ArrayList<>());
        states = new HashMap<>();
        statusInfo = new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null);

        ThingUID bridgeUID = new ThingUID("ecoflow", "ecoflow-api", "account");
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getBridgeUID()).thenReturn(bridgeUID);
        when(thing.getStatus()).thenAnswer(i -> statusInfo.getStatus());
        when(thing.getStatusInfo()).thenAnswer(i -> statusInfo);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("serialNumber", SERIAL)));
        when(thing.getChannels()).thenReturn(List.of());

        when(apiHandler.getApi()).thenReturn(api);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(bridge.getHandler()).thenReturn(apiHandler);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(any())).thenReturn(bridge);
        doAnswer(i -> {
            statusInfo = i.getArgument(1);
            return null;
        }).when(callback).statusUpdated(any(), any());
        doAnswer(i -> {
            String channelId = ((ChannelUID) i.getArgument(0)).getId();
            Objects.requireNonNull(states.computeIfAbsent(channelId, k -> new ArrayList<>())).add(i.getArgument(1));
            return null;
        }).when(callback).stateUpdated(any(), any());

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.submit(any(Runnable.class))).thenAnswer(i -> {
            submittedTasks.add(i.getArgument(0));
            return mock(Future.class);
        });
        when(scheduler.scheduleWithFixedDelay(any(), anyLong(), anyLong(), any()))
                .thenAnswer(i -> mock(ScheduledFuture.class));

        DeltaProHandler created;
        try (MockedStatic<ThreadPoolManager> pools = mockStatic(ThreadPoolManager.class)) {
            pools.when(() -> ThreadPoolManager.getScheduledPool(anyString())).thenReturn(scheduler);
            created = new DeltaProHandler(thing);
        }
        created.setCallback(callback);
        created.initialize();
        return created;
    }

    @BeforeEach
    void setUp() throws Exception {
        handler = createHandler();
        List<DeviceListResponseEntry> devices = List.of(Objects.requireNonNull(
                new Gson().fromJson("{\"sn\":\"" + SERIAL + "\",\"online\":1,\"productName\":\"DELTA Pro\"}",
                        DeviceListResponseEntry.class)));
        when(api.getDeviceList()).thenReturn(devices);
        when(api.getDeviceData(SERIAL)).thenReturn(new JsonObject());
    }

    private void connect() {
        handler.handleMqttConnected();
        List<Runnable> tasks;
        synchronized (submittedTasks) {
            tasks = List.copyOf(submittedTasks);
            submittedTasks.clear();
        }
        tasks.forEach(Runnable::run);
    }

    private State lastState(String channelId) {
        List<State> list = states.get(channelId);
        assertNotNull(list, "Expected state update for channel " + channelId);
        assertFalse(list.isEmpty(), "Expected non-empty state updates for channel " + channelId);
        return list.get(list.size() - 1);
    }

    private void assertQuantity(double expected, javax.measure.Unit<?> expectedUnit, String channelId) {
        State state = lastState(channelId);
        assertInstanceOf(QuantityType.class, state, "Expected QuantityType for channel " + channelId);
        QuantityType<?> qty = (QuantityType<?>) state;
        assertEquals(expectedUnit, qty.getUnit(), "Unexpected unit for channel " + channelId);
        assertEquals(expected, qty.doubleValue(), 1e-6, "Unexpected value for channel " + channelId);
    }

    @Test
    void initialDeviceDataMapsAllChannelGroupsAndUnits() throws Exception {
        JsonObject snapshot = JsonParser.parseString("""
                {
                  "ems.f32LcdShowSoc": 82.5,
                  "pd.wattsInSum": 650,
                  "pd.wattsOutSum": 240,
                  "ems.chgRemainTime": 180,
                  "ems.dsgRemainTime": 5999,
                  "bmsMaster.temp": 25,
                  "bmsMaster.vol": 51200,
                  "bmsMaster.amp": 12500,
                  "inv.chargerType": 3,
                  "ems.maxChargeSoc": 95,
                  "ems.minDsgSoc": 15,
                  "pd.bppowerSoc": 20,
                  "pd.watthisconfig": 1,
                  "inv.cfgSlowChgWatts": 1200,
                  "inv.acInVol": 230500,
                  "inv.acInAmp": 5200,
                  "inv.inputWatts": 1200,
                  "inv.acInFreq": 50,
                  "pd.chgPowerAc": 45000,
                  "inv.cfgAcEnabled": 1,
                  "inv.cfgAcXboost": 0,
                  "inv.invOutVol": 229800,
                  "inv.invOutAmp": 1050,
                  "inv.outputWatts": 240,
                  "inv.invOutFreq": 50,
                  "inv.outTemp": 31,
                  "pd.dsgPowerAc": 32000,
                  "pd.dcOutState": 1,
                  "mppt.carState": 1,
                  "pd.usb1Watts": 10,
                  "pd.usb2Watts": 5,
                  "pd.qcUsb1Watts": 18,
                  "pd.qcUsb2Watts": 0,
                  "pd.typec1Watts": 65,
                  "pd.typec2Watts": 45,
                  "mppt.carOutVol": 126,
                  "mppt.carOutAmp": 150,
                  "mppt.carOutWatts": 189,
                  "pd.dsgPowerDc": 1500,
                  "mppt.inVol": 854,
                  "mppt.inAmp": 760,
                  "mppt.inWatts": 6490,
                  "mppt.chgState": 1,
                  "mppt.chgType": 2,
                  "pd.chgSunPower": 12345
                }
                """).getAsJsonObject();
        when(api.getDeviceData(SERIAL)).thenReturn(snapshot);

        connect();

        assertEquals(ThingStatus.ONLINE, statusInfo.getStatus());
        assertEquals(new DecimalType(82.5), lastState(CHANNEL_ID_BATTERY_SOC));
        assertEquals(new QuantityType<>(650.0, Units.WATT), lastState(CHANNEL_ID_INPUT_POWER));
        assertEquals(new QuantityType<>(240.0, Units.WATT), lastState(CHANNEL_ID_OUTPUT_POWER));
        assertEquals(new QuantityType<>(180.0, Units.MINUTE), lastState(CHANNEL_ID_REMAINING_CHARGE_TIME));
        assertEquals(new QuantityType<>(5999.0, Units.MINUTE), lastState(CHANNEL_ID_REMAINING_DISCHARGE_TIME));

        assertEquals(new QuantityType<>(25.0, SIUnits.CELSIUS), lastState(CHANNEL_ID_BATTERY_TEMPERATURE));
        assertEquals(new QuantityType<>(51.2, Units.VOLT), lastState(CHANNEL_ID_BATTERY_VOLTAGE));
        assertEquals(new QuantityType<>(12.5, Units.AMPERE), lastState(CHANNEL_ID_BATTERY_CURRENT));
        assertEquals(new StringType("solar"), lastState(CHANNEL_ID_BATTERY_CHARGER_TYPE));
        assertEquals(new PercentType(95), lastState(CHANNEL_ID_BATTERY_CHARGE_LIMIT));
        assertEquals(new PercentType(15), lastState(CHANNEL_ID_BATTERY_DISCHARGE_LIMIT));
        assertEquals(new PercentType(20), lastState(CHANNEL_ID_BATTERY_BACKUP_RESERVE));
        assertEquals(OnOffType.ON, lastState(CHANNEL_ID_BATTERY_BACKUP_RESERVE_ENABLED));

        assertEquals(new QuantityType<>(1200.0, Units.WATT), lastState(CHANNEL_ID_AC_IN_CHARGING_POWER));
        assertEquals(new QuantityType<>(230.5, Units.VOLT), lastState(CHANNEL_ID_AC_IN_VOLTAGE));
        assertEquals(new QuantityType<>(5.2, Units.AMPERE), lastState(CHANNEL_ID_AC_IN_CURRENT));
        assertEquals(new QuantityType<>(1200.0, Units.WATT), lastState(CHANNEL_ID_AC_IN_POWER));
        assertEquals(new QuantityType<>(50.0, Units.HERTZ), lastState(CHANNEL_ID_AC_IN_FREQUENCY));
        assertEquals(new QuantityType<>(45000.0, Units.WATT_HOUR), lastState(CHANNEL_ID_AC_IN_ENERGY));

        assertEquals(OnOffType.ON, lastState(CHANNEL_ID_AC_OUT_ENABLED));
        assertEquals(OnOffType.OFF, lastState(CHANNEL_ID_AC_OUT_XBOOST_ENABLED));
        assertEquals(new QuantityType<>(229.8, Units.VOLT), lastState(CHANNEL_ID_AC_OUT_VOLTAGE));
        assertEquals(new QuantityType<>(1.05, Units.AMPERE), lastState(CHANNEL_ID_AC_OUT_CURRENT));
        assertEquals(new QuantityType<>(240.0, Units.WATT), lastState(CHANNEL_ID_AC_OUT_POWER));
        assertEquals(new QuantityType<>(50.0, Units.HERTZ), lastState(CHANNEL_ID_AC_OUT_FREQUENCY));
        assertEquals(new QuantityType<>(31.0, SIUnits.CELSIUS), lastState(CHANNEL_ID_AC_OUT_TEMPERATURE));
        assertEquals(new QuantityType<>(32000.0, Units.WATT_HOUR), lastState(CHANNEL_ID_AC_OUT_ENERGY));

        assertEquals(OnOffType.ON, lastState(CHANNEL_ID_USB_OUT_ENABLED));
        assertEquals(OnOffType.ON, lastState(CHANNEL_ID_12V_OUT_ENABLED));
        assertEquals(new QuantityType<>(10.0, Units.WATT), lastState(CHANNEL_ID_USB1_OUTPUT_POWER));
        assertEquals(new QuantityType<>(5.0, Units.WATT), lastState(CHANNEL_ID_USB2_OUTPUT_POWER));
        assertEquals(new QuantityType<>(18.0, Units.WATT), lastState(CHANNEL_ID_QCUSB1_OUTPUT_POWER));
        assertEquals(new QuantityType<>(0.0, Units.WATT), lastState(CHANNEL_ID_QCUSB2_OUTPUT_POWER));
        assertEquals(new QuantityType<>(65.0, Units.WATT), lastState(CHANNEL_ID_USBC1_OUTPUT_POWER));
        assertEquals(new QuantityType<>(45.0, Units.WATT), lastState(CHANNEL_ID_USBC2_OUTPUT_POWER));
        assertQuantity(12.6, Units.VOLT, CHANNEL_ID_12V_OUT_VOLTAGE);
        assertQuantity(1.5, Units.AMPERE, CHANNEL_ID_12V_OUT_CURRENT);
        assertQuantity(18.9, Units.WATT, CHANNEL_ID_12V_OUT_POWER);
        assertQuantity(1500.0, Units.WATT_HOUR, CHANNEL_ID_DC_OUT_ENERGY);

        assertQuantity(85.4, Units.VOLT, CHANNEL_ID_PV_IN_VOLTAGE);
        assertQuantity(7.6, Units.AMPERE, CHANNEL_ID_PV_IN_CURRENT);
        assertQuantity(649.0, Units.WATT, CHANNEL_ID_PV_IN_POWER);
        assertEquals(new StringType("charging"), lastState(CHANNEL_ID_PV_IN_STATE));
        assertEquals(new StringType("solar"), lastState(CHANNEL_ID_PV_IN_TYPE));
        assertEquals(new QuantityType<>(12345.0, Units.WATT_HOUR), lastState(CHANNEL_ID_SOLAR_ENERGY));
    }

    @Test
    void mqttQuotaUpdatesPrefixedAndTypeCodeFormats() {
        connect();

        handler.handleQuotaMessage(JsonParser.parseString("""
                {
                  "id": 1001,
                  "version": "1.0",
                  "params": {
                    "pd.bppowerSoc": 85,
                    "mppt.inWatts": 1250,
                    "ems.f32LcdShowSoc": 74.5
                  }
                }
                """).getAsJsonObject());

        assertEquals(new PercentType(85), lastState(CHANNEL_ID_BATTERY_BACKUP_RESERVE));
        assertEquals(new QuantityType<>(125.0, Units.WATT), lastState(CHANNEL_ID_PV_IN_POWER));
        assertEquals(new DecimalType(74.5), lastState(CHANNEL_ID_BATTERY_SOC));

        // Fallback format with typeCode and unprefixed keys
        handler.handleQuotaMessage(JsonParser.parseString("""
                {
                  "typeCode": "pdStatus",
                  "params": {
                    "bppowerSoc": 30,
                    "wattsInSum": 500
                  }
                }
                """).getAsJsonObject());

        assertEquals(new PercentType(30), lastState(CHANNEL_ID_BATTERY_BACKUP_RESERVE));
        assertEquals(new QuantityType<>(500.0, Units.WATT), lastState(CHANNEL_ID_INPUT_POWER));
    }

    @Test
    void lcdShowSocFallbackOnlyAppliesBeforePreciseSoc() {
        connect();

        handler.handleQuotaMessage(JsonParser.parseString("""
                {
                  "params": {
                    "ems.lcdShowSoc": 60
                  }
                }
                """).getAsJsonObject());
        assertEquals(new DecimalType(60), lastState(CHANNEL_ID_BATTERY_SOC));

        handler.handleQuotaMessage(JsonParser.parseString("""
                {
                  "params": {
                    "ems.f32LcdShowSoc": 60.4,
                    "ems.lcdShowSoc": 60
                  }
                }
                """).getAsJsonObject());
        assertEquals(new DecimalType(60.4), lastState(CHANNEL_ID_BATTERY_SOC));

        // Subsequent integer-only update must not overwrite precise SoC
        handler.handleQuotaMessage(JsonParser.parseString("""
                {
                  "params": {
                    "ems.lcdShowSoc": 60
                  }
                }
                """).getAsJsonObject());
        assertEquals(new DecimalType(60.4), lastState(CHANNEL_ID_BATTERY_SOC));
    }

    @Test
    void backupReserveCommandsMatchDeltaProProtocol() throws Exception {
        connect();

        handler.handleCommand(new ChannelUID(thingUID, CHANNEL_ID_BATTERY_BACKUP_RESERVE), new PercentType(85));

        ArgumentCaptor<JsonObject> captor = ArgumentCaptor.forClass(JsonObject.class);
        verify(api).sendSetRequest(eq(SERIAL), captor.capture());

        JsonObject sent = captor.getValue();
        assertEquals("1.0", sent.get("version").getAsString());
        JsonObject params = sent.getAsJsonObject("params");
        assertEquals(32, params.get("cmdSet").getAsInt());
        assertEquals(94, params.get("id").getAsInt());
        assertEquals(1, params.get("isConfig").getAsInt());
        assertEquals(85, params.get("bpPowerSoc").getAsInt());
        assertEquals(0, params.get("minDsgSoc").getAsInt());
        assertEquals(0, params.get("maxChgSoc").getAsInt());

        // Clamping out-of-range DecimalType values
        JsonObject clampedHigh = handler.convertCommand(CHANNEL_ID_BATTERY_BACKUP_RESERVE, new DecimalType(120))
                .orElseThrow();
        assertEquals(100, clampedHigh.getAsJsonObject("params").get("bpPowerSoc").getAsInt());

        JsonObject clampedLow = handler.convertCommand(CHANNEL_ID_BATTERY_BACKUP_RESERVE, new DecimalType(-10))
                .orElseThrow();
        assertEquals(0, clampedLow.getAsJsonObject("params").get("bpPowerSoc").getAsInt());
    }

    @Test
    void backupReserveTogglePreservesLastKnownLevel() {
        connect();

        handler.handleQuotaMessage(JsonParser.parseString("""
                {
                  "params": {
                    "pd.bppowerSoc": 35
                  }
                }
                """).getAsJsonObject());

        JsonObject disableReq = handler.convertCommand(CHANNEL_ID_BATTERY_BACKUP_RESERVE_ENABLED, OnOffType.OFF)
                .orElseThrow();
        JsonObject disableParams = disableReq.getAsJsonObject("params");
        assertEquals(32, disableParams.get("cmdSet").getAsInt());
        assertEquals(94, disableParams.get("id").getAsInt());
        assertEquals(0, disableParams.get("isConfig").getAsInt());
        assertEquals(35, disableParams.get("bpPowerSoc").getAsInt());
        assertEquals(0, disableParams.get("minDsgSoc").getAsInt());
        assertEquals(0, disableParams.get("maxChgSoc").getAsInt());

        JsonObject enableReq = handler.convertCommand(CHANNEL_ID_BATTERY_BACKUP_RESERVE_ENABLED, OnOffType.ON)
                .orElseThrow();
        JsonObject enableParams = enableReq.getAsJsonObject("params");
        assertEquals(1, enableParams.get("isConfig").getAsInt());
        assertEquals(35, enableParams.get("bpPowerSoc").getAsInt());
    }

    @Test
    void otherControlCommandsUseExpectedCmdIds() {
        JsonObject chargeLimit = handler.convertCommand(CHANNEL_ID_BATTERY_CHARGE_LIMIT, new PercentType(90))
                .orElseThrow().getAsJsonObject("params");
        assertEquals(32, chargeLimit.get("cmdSet").getAsInt());
        assertEquals(49, chargeLimit.get("id").getAsInt());
        assertEquals(90, chargeLimit.get("maxChgSoc").getAsInt());

        JsonObject dischargeLimit = handler.convertCommand(CHANNEL_ID_BATTERY_DISCHARGE_LIMIT, new PercentType(15))
                .orElseThrow().getAsJsonObject("params");
        assertEquals(32, dischargeLimit.get("cmdSet").getAsInt());
        assertEquals(51, dischargeLimit.get("id").getAsInt());
        assertEquals(15, dischargeLimit.get("minDsgSoc").getAsInt());

        JsonObject acPowerKw = handler
                .convertCommand(CHANNEL_ID_AC_IN_CHARGING_POWER, new QuantityType<>(1.5, MetricPrefix.KILO(Units.WATT)))
                .orElseThrow().getAsJsonObject("params");
        assertEquals(32, acPowerKw.get("cmdSet").getAsInt());
        assertEquals(69, acPowerKw.get("id").getAsInt());
        assertEquals(1500, acPowerKw.get("slowChgPower").getAsInt());

        JsonObject acPowerDecimal = handler.convertCommand(CHANNEL_ID_AC_IN_CHARGING_POWER, new DecimalType(600))
                .orElseThrow().getAsJsonObject("params");
        assertEquals(600, acPowerDecimal.get("slowChgPower").getAsInt());

        JsonObject acEnabled = handler.convertCommand(CHANNEL_ID_AC_OUT_ENABLED, OnOffType.ON).orElseThrow()
                .getAsJsonObject("params");
        assertEquals(66, acEnabled.get("id").getAsInt());
        assertEquals(1, acEnabled.get("enabled").getAsInt());
        assertFalse(acEnabled.has("xboost"));

        JsonObject xboost = handler.convertCommand(CHANNEL_ID_AC_OUT_XBOOST_ENABLED, OnOffType.OFF).orElseThrow()
                .getAsJsonObject("params");
        assertEquals(66, xboost.get("id").getAsInt());
        assertEquals(0, xboost.get("xboost").getAsInt());
        assertFalse(xboost.has("enabled"));

        JsonObject usb = handler.convertCommand(CHANNEL_ID_USB_OUT_ENABLED, OnOffType.ON).orElseThrow()
                .getAsJsonObject("params");
        assertEquals(34, usb.get("id").getAsInt());
        assertEquals(1, usb.get("enabled").getAsInt());

        JsonObject car = handler.convertCommand(CHANNEL_ID_12V_OUT_ENABLED, OnOffType.OFF).orElseThrow()
                .getAsJsonObject("params");
        assertEquals(81, car.get("id").getAsInt());
        assertEquals(0, car.get("enabled").getAsInt());
    }
}
