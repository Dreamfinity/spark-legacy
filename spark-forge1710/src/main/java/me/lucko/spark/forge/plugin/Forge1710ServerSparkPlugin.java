/*
 * This file is part of spark.
 *
 *  Copyright (c) lucko (Luck) <luck@lucko.me>
 *  Copyright (c) contributors
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package me.lucko.spark.forge.plugin;

import com.google.common.collect.Queues;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import me.lucko.spark.common.platform.PlatformInfo;
import me.lucko.spark.common.platform.world.WorldInfoProvider;
import me.lucko.spark.common.prometheus.MetricWriter;
import me.lucko.spark.common.prometheus.PrometheusExporter;
import me.lucko.spark.common.sampler.ThreadDumper;
import me.lucko.spark.common.tick.TickHook;
import me.lucko.spark.common.tick.TickReporter;
import me.lucko.spark.forge.*;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;

import java.util.List;
import java.util.Queue;
import java.util.stream.Stream;

public class Forge1710ServerSparkPlugin extends Forge1710SparkPlugin {
    private final Queue<Runnable> scheduledServerTasks = Queues.newArrayDeque();

    private final ThreadDumper.GameThread gameThreadDumper;
    private PrometheusExporter exporter;

    public static Forge1710ServerSparkPlugin register(Forge1710SparkMod mod, FMLServerStartingEvent event) {
        Forge1710ServerSparkPlugin plugin = new Forge1710ServerSparkPlugin(mod, event.getServer());
        plugin.enable();
        plugin.exporter = PrometheusExporter.startIfConfigured(plugin.platform, plugin::collectWorlds);

        FMLCommonHandler.instance().bus().register(plugin);

        // register commands & permissions
        event.registerServerCommand(plugin.new VanillaCommand());

        return plugin;
    }

    @Override
    public void disable() {
        if (this.exporter != null) {
            this.exporter.close();
            this.exporter = null;
        }
        super.disable();
        FMLCommonHandler.instance().bus().unregister(this);
    }

    // Runs on the exporter's HTTP thread: only reads sizes of the server's lists, never iterates them. A size read
    // during a tick may be off by a few, which is fine for a gauge.
    private void collectWorlds(MetricWriter w) {
        w.gauge("spark_players_online", "Players online.", this.server.getCurrentPlayerCount());
        WorldServer[] worlds = this.server.worldServers;
        for (WorldServer world : worlds) {
            if (world != null) {
                w.gauge("spark_world_entities", "Loaded entities per world.", world.loadedEntityList.size(), worldLabels(world));
            }
        }
        for (WorldServer world : worlds) {
            if (world != null) {
                w.gauge("spark_world_tile_entities", "Loaded tile entities per world.", world.loadedTileEntityList.size(), worldLabels(world));
            }
        }
        for (WorldServer world : worlds) {
            if (world != null) {
                w.gauge("spark_world_chunks", "Loaded chunks per world.", world.getChunkProvider().getLoadedChunkCount(), worldLabels(world));
            }
        }
    }

    // Dimension names repeat between mods' dimensions, so the id is what tells worlds apart.
    private static String[] worldLabels(WorldServer world) {
        return new String[]{"dim", Integer.toString(world.provider.dimensionId), "world", world.provider.getDimensionName()};
    }

    @SubscribeEvent
    public void onServerTickEnd(TickEvent.ServerTickEvent event) {
        if(event.phase == TickEvent.Phase.START) {
            synchronized(scheduledServerTasks) {
                while (!scheduledServerTasks.isEmpty())
                {
                    scheduledServerTasks.poll().run();
                }
            }
        }
    }

    private final MinecraftServer server;

    public Forge1710ServerSparkPlugin(Forge1710SparkMod mod, MinecraftServer server) {
        super(mod);
        this.server = server;
        this.gameThreadDumper = new ThreadDumper.GameThread();
        this.gameThreadDumper.setThread(Thread.currentThread());
    }

    @Override
    public ThreadDumper getDefaultThreadDumper() {
        return this.gameThreadDumper.get();
    }

    @Override
    public boolean hasPermission(ICommandSender sender, String permission) {
        if (sender instanceof EntityPlayerMP) {
            EntityPlayerMP player = (EntityPlayerMP)sender;
            if(isOp(player))
                return true;
            else {
                String serverOwner = MinecraftServer.getServer().getServerOwner();
                if(player.getGameProfile().getName() != null && serverOwner != null)
                    return serverOwner.equals(player.getGameProfile().getName());
                else
                    return false;
            }
        } else {
            return true;
        }
    }

    @Override
    public Stream<Forge1710CommandSender> getCommandSenders() {
        return Stream.concat(
                ((List<EntityPlayer>)this.server.getConfigurationManager().playerEntityList).stream(),
            Stream.of(this.server)
        ).map(sender -> new Forge1710CommandSender(sender, this));
    }

    @Override
    public TickHook createTickHook() {
        return new Forge1710TickHook(TickEvent.Type.SERVER);
    }

    @Override
    public TickReporter createTickReporter() {
        return new Forge1710TickReporter(TickEvent.Type.SERVER);
    }

    @Override
    public WorldInfoProvider createWorldInfoProvider() {
        return new Forge1710WorldInfoProvider.Server(FMLCommonHandler.instance().getMinecraftServerInstance());
    }

    @Override
    public void executeSync(Runnable task) {
        synchronized (scheduledServerTasks) {
            scheduledServerTasks.add(task);
        }
    }

    @Override
    public PlatformInfo getPlatformInfo() {
        return new Forge1710PlatformInfo(PlatformInfo.Type.SERVER);
    }

    @Override
    public String getCommandName() {
        return "spark";
    }
}
