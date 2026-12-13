<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHDeathSpectating

*Remplace l'écran de mort : quelques secondes en spectateur avant la réapparition, avec perte d'exp.*

<img src="https://img.shields.io/badge/Paper-26.3-f2a900?style=for-the-badge" alt="Paper 26.3"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Écran de mort : quelques secondes en spectateur avant la réapparition, avec perte d'exp, et hologramme de mort à l'endroit où un joueur meurt.

Utilisé sur : **Opale · Lobby**.

Deux fonctions, chacune allumée ou éteinte dans `features` de `config.yml` : `spectating` (la mort en spectateur ; le lobby ne l'a pas) et `hologram` (l'hologramme de mort).

## Dépendances

- Obligatoires : aucune
- Optionnelles : `packetevents` (masque le menu de choix de joueur du mode spectateur), `PlaceholderAPI` (lignes de l'hologramme), `SHNetwork` (mode réseau), `HuskSync`

## Fonctionnement

Le coup mortel est annulé : le joueur ne meurt pas vraiment, donc l'écran de mort et le rechargement du monde n'existent pas. Le plugin refait ce que le jeu fait à la mort, dans les mondes de `worldWhitelist` :

- le Totem d'immortalité (tout objet portant le composant `death_protection`), sauf pour les dégâts qui traversent l'invulnérabilité (vide, `/kill`) ;
- la Malédiction de disparition (détruit l'objet), sans `keepInventory` ;
- les drops (l'objet tenu au curseur et la grille de fabrication y comptent, l'inventaire ouvert est fermé), `keepInventory`, les statistiques et le tueur (`getKiller()`), avec un vrai `PlayerDeathEvent` portant la vraie source de dégâts ;
- une perte d'exp de `expLossPercentage` %, lâchée au sol.

Puis `spectatingDuration` secondes en spectateur, caméra fixée au point de la mort et tournée vers le responsable, et la réapparition par `spawnCommand` (tout de suite si un autre plugin refuse l'apparition de la caméra). Un joueur mort ne peut être téléporté que par le plugin : les téléportations des autres plugins sont refusées jusqu'à sa réapparition. Clients de la 1.19.4 à la dernière version (via ViaVersion).

## Hologramme de mort

À chaque mort dans un monde de `hologram.worlds` (celle du jeu comme la mort en spectateur du plugin), un text display avec le nom de la victime et celui du tueur (`lines-with-killer`, `lines-without-killer`, MiniMessage ou codes `&`, placeholders `%victim%`, `%killer%` et ceux de PlaceholderAPI) et, au-dessus, un item display (`hologram.item.type` : `WEAPON`, `VICTIM_HEAD`, `CUSTOM` ou `NONE`) apparaissent `hologram.duration` secondes. Ils sont envoyés par paquets aux seuls joueurs à moins de `hologram.view-distance` blocs : aucune entité n'existe sur le serveur. Les réglages sont lus à chaque mort.

## Mode réseau

Avec **SHNetwork** installé (et `reseau.actif: true`, valeur par défaut), l'état « mort, en attente de réapparition » est dans MariaDB (table `shdeathspectating_morts` : `uuid`, `since`), partagée entre les serveurs de jeu, et non dans `spectating.yml` :

- la mort et la réapparition s'écrivent en base, sur un fil à part ;
- au départ d'un joueur, SHNetwork attend que ces écritures soient finies ;
- à son arrivée sur l'autre serveur, la base est relue : un joueur parti mort réapparaît exactement comme après une déconnexion sur un serveur seul (survie, commande de spawn, vie pleine), au lieu de rester spectateur, sans caméra, sur le serveur d'arrivée ;
- avec HuskSync, qui réapplique le gamemode du joueur à son arrivée, la réapparition attend la fin de sa synchronisation (`reseau.attente-synchro-secondes` au plus).

`/shdeathspectating import` copie une fois les joueurs encore marqués dans `spectating.yml` vers la base. En mode réseau, `spectating.yml` n'est pas écrit.

Sans SHNetwork, ou sans les clés `reseau` dans la configuration, l'état de mort reste local, dans le fichier `spectating.yml`. Si la base est injoignable, le joueur garde l'état de mort local de son serveur. La table se crée toute seule au démarrage, ou à la main avec `sql/schema.sql`.

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shdeathspectating import` | — | Copie les morts de `spectating.yml` dans la base partagée (mode réseau). | `shdeathspectating.admin.import` |
| `/shdeathspectating reload` | — | Relit `config.yml` et `messages.yml`, appliqué aux morts suivantes. En cas d'erreur YAML, l'ancienne configuration reste en place et le fichier fautif est indiqué. La section `reseau` demande un redémarrage. | `shdeathspectating.admin.reload` |
| `/shdeathspectating respawn <joueur>` | — | Fait réapparaître un joueur resté en état de mort ; refusé s'il n'est pas mort. | `shdeathspectating.admin.respawn` |

La console peut utiliser les trois. `reload` relit aussi les réglages de l'hologramme ; la fonction `features.spectating` demande un redémarrage.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shdeathspectating.admin` | Toutes les sous-commandes de `/shdeathspectating`. | `op` |
| `shdeathspectating.admin.import` | `/shdeathspectating import`. | `op` |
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

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
