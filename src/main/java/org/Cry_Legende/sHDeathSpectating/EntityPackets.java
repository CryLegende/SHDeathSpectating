package org.Cry_Legende.sHDeathSpectating;

import org.Cry_Legende.socle.PontServeur;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

/**
 * Une entité montrée aux joueurs sans qu'elle existe sur le serveur : ses paquets, fabriqués par le serveur lui-même (voir
 * {@link PontServeur}). Sur un serveur où un rouage manque, la construction échoue : l'hologramme de mort est désactivé.
 */
final class EntityPackets {

    private final PontServeur server;

    EntityPackets() throws ReflectiveOperationException {
        this.server = PontServeur.creer();
    }

    /**
     * Apparition d'une entité construite mais jamais ajoutée au monde : ajout puis toutes ses données qui diffèrent
     * des valeurs par défaut, en un seul paquet groupé (le client applique les deux dans la même image), sous le
     * numéro et l'UUID donnés.
     */
    Object spawn(Entity entity, int id, UUID uuid, double x, double y, double z, float yaw, float pitch) {
        Object handle = server.handle(entity);
        Object add = server.apparition(server.type(handle), id, uuid, x, y, z, pitch, yaw, 0, 0.0);
        Object data = server.donnees(id, server.valeurs(handle));
        return data == null ? add : server.lot(List.of(add, data));
    }

    /** Retrait chez le client. */
    Object remove(int... ids) {
        return server.retrait(ids);
    }

    /** Envoie un paquet au joueur (sans effet s'il n'est plus connecté). */
    void send(Player player, Object packet) {
        server.envoyer(player, packet);
    }
}
