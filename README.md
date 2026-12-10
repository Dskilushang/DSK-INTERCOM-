# RégieTalk — prototype d’intercom Android hors ligne

Projet indépendant de WaveBench et TempoDeck. Le nom RégieTalk est provisoire.

## Comportement prévu dans ce prototype

- Jusqu’à **6 téléphones Android** par session (la régie et cinq caméras).
- Création d’une régie sur un téléphone et découverte locale de la session par les autres.
- Mode **talkie-walkie push-to-talk** : maintenir le bouton pour prendre la parole, relâcher pour libérer le canal. Un seul locuteur à la fois pour éviter les collisions.
- Sélection du destinataire : toute l’équipe ou une personne précise. La réception est automatique; il n’y a aucun appel à décrocher.
- Voix PCM mono à 16 kHz transportée sur le réseau local; aucun appel téléphonique, crédit ou serveur Internet n’est utilisé.

## Connexion locale requise

Cette première version utilise **le Wi-Fi local/hotspot**, pas le Bluetooth entre téléphones. Pour un intercom audio de groupe, c’est le choix hors ligne le plus réaliste pour la portée et le débit. Un téléphone peut créer un hotspot local, puis les autres s’y connectent; l’accès Internet et les données mobiles ne sont pas nécessaires. Les appareils doivent être sur le même réseau local et rester à portée de celui-ci.

Le Bluetooth seul n’est pas encore implémenté. Sa portée et le nombre de liaisons audio simultanées varient selon les téléphones; il faudrait un essai sur les appareils de l’équipe avant de le promettre comme mode fiable.

## Compilation et essai

Ouvrir le dossier dans Android Studio avec JDK 17, Android SDK API 35 et Gradle 8.9 ou ultérieur, puis lancer :

```sh
gradle assembleDebug
```

La régie doit être créée depuis un téléphone connecté au hotspot/Wi-Fi local; les autres choisissent **Rechercher une régie locale**. Accorder l’autorisation du micro puis maintenir le bouton turquoise pour parler. Pour éviter l’écho, utiliser de préférence des écouteurs/casques pendant les essais.

L’environnement de création ne contient pas Gradle ni le SDK Android : aucune compilation APK ni vérification sur de vrais téléphones n’a encore été possible. Garder l’application au premier plan pendant ce prototype; le service audio persistant écran verrouillé n’est pas encore ajouté. L’écran reste allumé pendant l’usage, ce qui peut consommer davantage de batterie. Désactiver les données mobiles si tu veux garantir qu’aucun autre service du téléphone n’utilise le forfait. La portée et la découverte réseau doivent être validées sur les modèles Android utilisés par l’équipe.
