package org.Cry_Legende.sHDeathSpectating;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

/**
 * Les quelques éléments internes du serveur qu'il faut pour montrer une entité aux joueurs sans qu'elle existe sur le
 * serveur : ses données synchronisées, les paquets d'apparition et de retrait, et leur envoi. Tout est cherché une fois,
 * par son nom Mojang ; sur un serveur où l'un d'eux manque, la construction échoue et l'hologramme de mort est désactivé.
 */
final class EntityPackets {

    private final MethodHandle entityHandle;
    private final MethodHandle entityData;
    private final MethodHandle nonDefaultValues;
    private final MethodHandle entityType;
    private final MethodHandle newAddEntity;
    private final MethodHandle newSetData;
    private final MethodHandle newBundle;
    private final MethodHandle newRemove;
    private final MethodHandle playerHandle;
    private final MethodHandle connection;
    private final MethodHandle send;
    private final Object noMotion;

    EntityPackets() throws ReflectiveOperationException {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        String craftBukkit = Bukkit.getServer().getClass().getPackageName();

        Method handle = Class.forName(craftBukkit + ".entity.CraftEntity").getMethod("getHandle");
        Class<?> entity = handle.getReturnType();
        this.entityHandle = lookup.unreflect(handle);
        Method data = entity.getMethod("getEntityData");
        this.entityData = lookup.unreflect(data);
        this.nonDefaultValues = lookup.unreflect(data.getReturnType().getMethod("getNonDefaultValues"));
        Method type = entity.getMethod("getType");
        this.entityType = lookup.unreflect(type);

        Class<?> vec3 = Class.forName("net.minecraft.world.phys.Vec3");
        this.noMotion = vec3.getField("ZERO").get(null);

        String packets = "net.minecraft.network.protocol.game.";
        this.newAddEntity = lookup.findConstructor(Class.forName(packets + "ClientboundAddEntityPacket"),
                MethodType.methodType(void.class, int.class, UUID.class, double.class, double.class, double.class,
                        float.class, float.class, type.getReturnType(), int.class, vec3, double.class));
        this.newSetData = lookup.findConstructor(Class.forName(packets + "ClientboundSetEntityDataPacket"),
                MethodType.methodType(void.class, int.class, List.class));
        this.newBundle = lookup.findConstructor(Class.forName(packets + "ClientboundBundlePacket"),
                MethodType.methodType(void.class, Iterable.class));
        this.newRemove = lookup.findConstructor(Class.forName(packets + "ClientboundRemoveEntitiesPacket"),
                MethodType.methodType(void.class, int[].class));

        Method player = Class.forName(craftBukkit + ".entity.CraftPlayer").getMethod("getHandle");
        Field connectionField = player.getReturnType().getField("connection");
        this.playerHandle = lookup.unreflect(player);
        this.connection = lookup.unreflectGetter(connectionField);
        this.send = lookup.unreflect(connectionField.getType().getMethod("send",
                Class.forName("net.minecraft.network.protocol.Packet")));
    }

    /**
     * Apparition d'une entité construite mais jamais ajoutée au monde : ajout puis toutes ses données qui diffèrent
     * des valeurs par défaut, en un seul paquet groupé (le client applique les deux dans la même image), sous le
     * numéro et l'UUID donnés. Ce sont les paquets que le serveur envoie pour une vraie entité qui arrive à portée.
     */
    Object spawn(Entity entity, int id, UUID uuid, double x, double y, double z, float yaw, float pitch) {
        try {
            Object handle = this.entityHandle.invoke(entity);
            List<?> values = (List<?>) this.nonDefaultValues.invoke(this.entityData.invoke(handle));
            // L'ordre du jeu : pitch puis yaw ; un display n'a pas de rotation de tête ni de vitesse
            Object add = this.newAddEntity.invoke(id, uuid, x, y, z, pitch, yaw, this.entityType.invoke(handle), 0,
                    this.noMotion, 0.0);
            if (values == null || values.isEmpty()) {
                return add;
            }
            return this.newBundle.invoke(List.of(add, this.newSetData.invoke(id, values)));
        } catch (Throwable e) {
            throw failure(e);
        }
    }

    /** Retrait des entités de ces numéros chez le client. */
    Object remove(int... ids) {
        try {
            return this.newRemove.invoke(ids);
        } catch (Throwable e) {
            throw failure(e);
        }
    }

    /** Envoie un paquet au joueur (sans effet s'il n'est plus connecté). */
    void send(Player player, Object packet) {
        try {
            Object connection = this.connection.invoke(this.playerHandle.invoke(player));
            if (connection != null) {
                this.send.invoke(connection, packet);
            }
        } catch (Throwable e) {
            throw failure(e);
        }
    }

    private static RuntimeException failure(Throwable e) {
        if (e instanceof RuntimeException runtime) {
            return runtime;
        }
        if (e instanceof Error error) {
            throw error;
        }
        return new IllegalStateException(e);
    }
}
