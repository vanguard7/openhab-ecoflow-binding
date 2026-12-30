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
package org.openhab.binding.ecoflow.internal.discovery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.ecoflow.internal.EcoflowBindingConstants.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.openhab.binding.ecoflow.internal.api.EcoflowApi;
import org.openhab.binding.ecoflow.internal.api.dto.response.DeviceListResponseEntry;
import org.openhab.binding.ecoflow.internal.handler.EcoflowApiHandler;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.discovery.DiscoveryListener;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;

import com.google.gson.Gson;

/**
 * Unit tests for {@link EcoflowDeviceDiscoveryService}.
 *
 * @author Danny Baumann - Initial contribution
 */
@NonNullByDefault
class EcoflowDeviceDiscoveryServiceTest {
    private static final Gson GSON = new Gson();

    @Test
    void discoversDeltaProAndExistingDevices() throws Exception {
        EcoflowApi api = mock(EcoflowApi.class);
        List<DeviceListResponseEntry> devices = List.of(entry("DCABZ1234567890", "My Delta Pro", 1, "DELTA Pro"),
                entry("DCABZ0987654321", "Delta Pro Fallback", 1, ""),
                entry("R331ZAB12345678", "Delta 2", 1, "DELTA 2"),
                entry("R351ZAB12345678", "Delta 2 Max", 1, "DELTA 2 Max"),
                entry("HW51ZAB12345678", "PowerStream 1", 1, "PowerStream"));
        when(api.getDeviceList()).thenReturn(devices);

        Bridge bridge = mock(Bridge.class);
        ThingUID bridgeUID = new ThingUID(THING_TYPE_API, "account");
        when(bridge.getUID()).thenReturn(bridgeUID);
        when(bridge.getThings()).thenReturn(List.of());

        EcoflowApiHandler bridgeHandler = mock(EcoflowApiHandler.class);
        when(bridgeHandler.getThing()).thenReturn(bridge);

        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.submit(any(Runnable.class))).thenAnswer(i -> {
            ((Runnable) i.getArgument(0)).run();
            return mock(Future.class);
        });
        doAnswer(i -> {
            ((Runnable) i.getArgument(0)).run();
            return null;
        }).when(scheduler).execute(any());

        List<DiscoveryResult> discovered = new ArrayList<>();
        DiscoveryListener listener = mock(DiscoveryListener.class);
        doAnswer(i -> {
            discovered.add(i.getArgument(1));
            return null;
        }).when(listener).thingDiscovered(any(), any());

        EcoflowDeviceDiscoveryService service;
        try (MockedStatic<ThreadPoolManager> pools = mockStatic(ThreadPoolManager.class)) {
            pools.when(() -> ThreadPoolManager.getScheduledPool(anyString())).thenReturn(scheduler);
            service = new EcoflowDeviceDiscoveryService();
        }
        service.setThingHandler(bridgeHandler);
        service.initialize();
        service.addDiscoveryListener(listener);

        service.startScanningWithApi(api);

        assertTrue(service.getSupportedThingTypes().contains(THING_TYPE_DELTA_PRO));
        assertTrue(service.getSupportedThingTypes().contains(THING_TYPE_DELTA2));
        assertTrue(service.getSupportedThingTypes().contains(THING_TYPE_DELTA2MAX));
        assertTrue(service.getSupportedThingTypes().contains(THING_TYPE_POWERSTREAM));
        assertEquals(5, discovered.size());
        assertEquals(new ThingUID(THING_TYPE_DELTA_PRO, bridgeUID, "DCABZ1234567890"), discovered.get(0).getThingUID());
        assertEquals("My Delta Pro", discovered.get(0).getLabel());
        assertEquals("DELTA Pro", discovered.get(0).getProperties().get(Thing.PROPERTY_MODEL_ID));

        assertEquals(new ThingUID(THING_TYPE_DELTA_PRO, bridgeUID, "DCABZ0987654321"), discovered.get(1).getThingUID());
        assertEquals("Delta Pro Fallback", discovered.get(1).getLabel());
        assertEquals("DELTA Pro", discovered.get(1).getProperties().get(Thing.PROPERTY_MODEL_ID));

        assertEquals(new ThingUID(THING_TYPE_DELTA2, bridgeUID, "R331ZAB12345678"), discovered.get(2).getThingUID());
        assertEquals(new ThingUID(THING_TYPE_DELTA2MAX, bridgeUID, "R351ZAB12345678"), discovered.get(3).getThingUID());
        assertEquals(new ThingUID(THING_TYPE_POWERSTREAM, bridgeUID, "HW51ZAB12345678"),
                discovered.get(4).getThingUID());
    }

    private static DeviceListResponseEntry entry(String sn, String deviceName, int online, String productName) {
        return Objects
                .requireNonNull(GSON.fromJson("{\"sn\":\"" + sn + "\",\"deviceName\":\"" + deviceName + "\",\"online\":"
                        + online + ",\"productName\":\"" + productName + "\"}", DeviceListResponseEntry.class));
    }
}
