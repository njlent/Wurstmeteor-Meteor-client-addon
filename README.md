<div align="center">
 <h1> <img style="text-align:center" src="img/artwork02.jpg"><br><br>Wurstmeteor Addon</h1>

<!-- <h1> <img src="img/icon.png" width="200px"><br/>Wurstmeteor Addon</h1>-->

 <img src="https://img.shields.io/badge/Meteor Client Addon-6f1ab1?logo=meteor&logoColor=white"/> 
 <br>
 <a href="https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases"><img src="https://img.shields.io/badge/minecraft-26.4.1-green"/></a>
 <a href="https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.2.06"><img src="https://img.shields.io/badge/minecraft-26.3-darkgreen"/></a>
 <a href="https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.2.05"><img src="https://img.shields.io/badge/minecraft-26.2-darkgreen"/></a>
 <a href="https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.2.04"><img src="https://img.shields.io/badge/minecraft-26.1-darkgreen"/></a>
 <br>
 <a href="https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.1.22"><img src="https://img.shields.io/badge/minecraft-1.21.11-darkgreen"/></a>
 <a href="https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.1.21"><img src="https://img.shields.io/badge/minecraft-1.21.10-darkgreen"/></a> 
 <a href="https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.1.22"><img src="https://img.shields.io/badge/minecraft-1.21.5-darkgreen"/></a>
 <a href="https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.1.22"><img src="https://img.shields.io/badge/minecraft-1.21.4-darkgreen"/></a>

</div>
<br/>

A [Meteor Client](https://github.com/MeteorDevelopment/meteor-client) addon that ports selected [Wurst Client](https://github.com/Wurst-Imperium/Wurst7) and [Wurst CevAPI](https://github.com/cev-api/Wurst7-CevAPI) features to Meteor.

## Download Supported versions (check branches for legacy code): 
- **Minecraft 26.4.1 ([latest](https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases))**
- **Minecraft 26.3 ([up to v0.2.06](https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.2.06))**
- **Minecraft 26.2 ([up to v0.2.05](https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.2.05))**
- **Minecraft 26.1 ([up to v0.2.04](https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.2.04))**
- **Minecraft 1.21.11 ([up to v0.1.22](https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.1.22))**
- **Minecraft 1.21.10 ([up to v0.1.21](https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.1.21))**
- **Minecraft 1.21.5 ([legacy v0.1.22](https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.1.22))**
- **Minecraft 1.21.4 ([legacy v0.1.22](https://github.com/njlent/Wurstmeteor-Meteor-client-addon/releases/tag/v0.1.22))**

## Included Modules (55)

`anti-blind`,`anti-cheat-detect`,`anti-drop`,`anti-spam`,`anti-void`,`anti-wobble`,`arrow-dmg`,`auto-disenchant`,`auto-drop`,`auto-farm`,`auto-librarian`,`auto-mine`,`auto-steal`,`auto-trader`,`barrier-esp`,`beacon-exploit`,`bedrock-stash`,`bonemeal-aura`,`cheat-detector`,`chest-search`,`command-scanner`,`creative-flight`,`criticals`,`damage-detect`,`enchantment-helper`,`extra-elytra`,`feed-aura`,`health-tags`,`infinite-reach`,`inv-walk`,`item-esp`,`kick-forensics`,`mace-dmg`,`mining-evidence`,`mob-health`,`multi-aura`,`new-chunks`,`pearl-esp`,`player-sonar`,`quick-shulker`,`roof-esp`,`silk-only`,`sky-build-esp`,`spear-assist`,`speed-hack`,`sus-no-more`,`target-place`,`treebot`,`trial-spawner-esp`,`vault-roll`,`villager-roll`,`warden-esp`,`wind-charge-key`,`wurst-trajectories`,`x-carry`

**Commands:** `.chest-search [query]`, `.villager-roll`, `.vault-roll`

## Active Stack

- Minecraft: `26.4.1`
- Fabric Loader: `0.20.1`
- Fabric API: `0.170.1+26.4.1`
- Meteor Client: `26.4.1-SNAPSHOT`
- Loom: `1.20-SNAPSHOT`
- Gradle: `9.9.4`
- Java: `25`

## Dev Notes

- Addon category: `Wurst`
- Package root: `de.njlent.wurstmeteor`
- Module source split:
  - `modules/combat`
  - `modules/misc`
  - `modules/movement`
  - `...`

The implementation is structured for easy extension: each module is isolated and uses Meteor-native events/utilities. 
<br>
<br>
If you have suggestions, find bugs or are missing modules you want added - feel free to open an <a href="https://github.com/njlent/Wurstmeteor-Meteor-client-addon/issues">issue</a>.

<br>
<img src="https://img.shields.io/github/downloads/njlent/Wurstmeteor-Meteor-client-addon/total"/>
<br>

> [!IMPORTANT]
> Check out my other Meteor addons:
>
> <table>
>   <tr>
>     <td valign="middle">
>       <img src="https://raw.githubusercontent.com/njlent/Minehop-Meteor-client-addon/refs/heads/main/img/icon.png" width="50" alt="WurstMeteor Addon icon">
>     </td>
>     <td valign="middle">
>       <a href="https://github.com/njlent/Minehop-Meteor-client-addon">Minehop Addon - Source Engine-style bunnyhopping</a>
>     </td>
>   </tr>
>   <tr>
>     <td valign="middle">
>       <img src="https://raw.githubusercontent.com/njlent/Damagenumbers-Meteor-client-addon/refs/heads/master/img/icon.png" width="50" alt="DamageNumbers Addon icon">
>     </td>
>     <td valign="middle">
>       <a href="https://github.com/njlent/Damagenumbers-Meteor-client-addon">DamageNumbers Addon - damage numbers and particles</a>
>     </td>
>   </tr>
> </table>
