// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import com.google.gson.JsonObject;

import cpw.mods.fml.common.network.FMLIndexedMessageToMessageCodec;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import cpw.mods.fml.relauncher.Side;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;

/** Counts the existing Forge payloads at the client play channel, without copying or re-encoding them. */
final class HologramAssemblyTrafficAudit extends ChannelDuplexHandler implements AutoCloseable {

    private static final String CHANNEL = "gtmb_hologram", HANDLER = "gtmb-assembly-traffic-audit";
    private static final int FRAME = 16, MASK = 17, CLOCK = 18, READY = 19;
    private final ChannelPipeline pipeline;
    private final long[] counts = new long[4], bytes = new long[4];

    HologramAssemblyTrafficAudit() {
        var channel = NetworkRegistry.INSTANCE.getChannel(CHANNEL, Side.CLIENT);
        require(channel != null, "Owned GTMB client channel unavailable");
        pipeline = channel.pipeline();
        var codec = pipeline.context(FMLIndexedMessageToMessageCodec.class);
        require(codec != null && pipeline.get(HANDLER) == null, "Owned GTMB client codec unavailable");
        pipeline.addBefore(codec.name(), HANDLER, this);
    }

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
        observe(message, false);
        context.fireChannelRead(message);
    }

    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
        observe(message, true);
        context.write(message, promise);
    }

    private void observe(Object message, boolean outbound) {
        if (!(message instanceof FMLProxyPacket packet) || !CHANNEL.equals(packet.channel())) return;
        var payload = packet.payload();
        if (!payload.isReadable()) return;
        int discriminator = payload.getUnsignedByte(payload.readerIndex());
        if (outbound ? discriminator != READY : discriminator < FRAME || discriminator > CLOCK) return;
        synchronized (this) {
            counts[discriminator - FRAME]++;
            bytes[discriminator - FRAME] += payload.readableBytes() - 1;
        }
    }

    synchronized JsonObject receipt() {
        var result = new JsonObject();
        result.addProperty("scope", "Forge application payload from paid confirmation through effect settlement");
        result.add("visualS2C", receipt(FRAME));
        result.add("maskS2C", receipt(MASK));
        result.add("clockS2C", receipt(CLOCK));
        result.add("readyC2S", receipt(READY));
        return result;
    }

    private JsonObject receipt(int discriminator) {
        var result = new JsonObject();
        result.addProperty("packets", counts[discriminator - FRAME]);
        result.addProperty("payloadBytes", bytes[discriminator - FRAME]);
        return result;
    }

    @Override
    public void close() {
        if (pipeline.get(HANDLER) == this) pipeline.remove(this);
    }
}
