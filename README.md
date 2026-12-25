<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHDeathSpectating

*Remplace l'écran de mort : quelques secondes en spectateur avant la réapparition, avec perte d'exp.*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Écran de mort : quelques secondes en spectateur avant la réapparition, avec perte d'exp, et hologramme de mort à l'endroit où un joueur meurt.

Utilisé sur : **Opale · Lobby**.

Trois fonctions, chacune allumée ou éteinte dans `features` de `config.yml` : `spectating` (la mort en spectateur ; le lobby ne l'a pas), `hologram` (l'hologramme de mort) et `soin-au-kill` (le tueur récupère de la vie, éteint par défaut).

## Dépendances

- Obligatoires : aucune
- Optionnelles : `packetevents` (masque le menu de choix de joueur du mode spectateur), `PlaceholderAPI` (lignes de l'hologramme)

## Fonctionnement

Le coup mortel est annulé : le joueur ne meurt pas vraiment, donc l'écran de mort et le rechargement du monde n'existent pas. Le plugin refait ce que le jeu fait à la mort, dans les mondes de `worldWhitelist` :

- le Totem d'immortalité (tout objet portant le composant `death_protection`), sauf pour les dégâts qui traversent l'invulnérabilité (vide, `/kill`) ;
- la Malédiction de disparition (l'objet disparaît au lieu de tomber), sauf si l'inventaire est gardé ;
- les drops (l'objet tenu au curseur et la grille de fabrication y comptent, l'inventaire ouvert est fermé), `keepInventory`, les statistiques, le tueur (`getKiller()`) et le lieu de la mort pour la boussole de récupération, avec un vrai `PlayerDeathEvent` portant la vraie source de dégâts ;
- une perte d'exp de `expLossPercentage` %, lâchée au sol, sauf si l'inventaire est gardé.

Les autres plugins agissent sur cet événement comme sur celui du jeu : garder l'inventaire (`setKeepInventory`) ou quelques objets (`getItemsToKeep`), changer les drops et l'exp, ou annuler la mort (le joueur vit et n'a rien perdu).

Puis `spectatingDuration` secondes en spectateur, caméra fixée au point de la mort et tournée vers le responsable, et la réapparition par `spawnCommand` (tout de suite si un autre plugin refuse l'apparition de la caméra). Un joueur mort ne peut plus être blessé (vide et `/kill` compris) et n'est téléporté que par le plugin : les téléportations des autres plugins sont refusées jusqu'à sa réapparition. S'il part pendant ces secondes, ou si le serveur s'arrête, une marque dans ses propres données le fait réapparaître à son retour. Clients de la 1.19.4 à la dernière version (via ViaVersion).

## Hologramme de mort

À chaque mort dans un monde de `hologram.worlds` (celle du jeu comme la mort en spectateur du plugin), un text display avec le nom de la victime et celui du tueur (`lines-with-killer`, `lines-without-killer`, MiniMessage ou codes `&`, placeholders `%victim%`, `%killer%` et ceux de PlaceholderAPI) et, au-dessus, un item display (`hologram.item.type` : `WEAPON`, `VICTIM_HEAD`, `CUSTOM` ou `NONE`) apparaissent `hologram.duration` secondes. Ils sont envoyés par paquets aux seuls joueurs à moins de `hologram.view-distance` blocs : aucune entité n'existe sur le serveur. Les réglages sont lus à chaque mort.

## Soin au kill

Quand un joueur en tue un autre dans un monde de `soin-au-kill.worlds`, il récupère `soin-au-kill.vie` points de vie (2 points = 1 coeur) au tick suivant, sans dépasser sa vie maximale. Se tuer soi-même ne soigne personne, et une victime tuée à distance (flèche, trident) ne soigne que si `soin-au-kill.projectiles` vaut `true`. Les réglages sont lus à chaque mort.

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shdeathspectating reload` | — | Relit `config.yml` et `messages.yml`, appliqué aux morts suivantes. En cas d'erreur YAML, l'ancienne configuration reste en place et le fichier fautif est indiqué. | `shdeathspectating.admin.reload` |
| `/shdeathspectating respawn <joueur>` | — | Fait réapparaître tout de suite un joueur mort ; refusé s'il n'est pas mort. | `shdeathspectating.admin.respawn` |

La console peut utiliser les deux. `reload` relit aussi les réglages de l'hologramme ; la fonction `features.spectating` demande un redémarrage.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shdeathspectating.admin` | Toutes les sous-commandes de `/shdeathspectating`. | `op` |
| `shdeathspectating.admin.reload` | `/shdeathspectating reload`. | `op` |
| `shdeathspectating.admin.respawn` | `/shdeathspectating respawn`. | `op` |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHDeathSpectating/
├── <a href="src/main/resources/config.yml">config.yml</a>
└── <a href="src/main/resources/messages.yml">messages.yml</a>
</pre>

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
