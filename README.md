# Nidaa Box — version pour box Android anciennes

Copie séparée de Nidaa Autonome (identifiant dj.nidaa.tv.box, s'installe à côté sans la remplacer). Écran ré-écrit pour les moteurs web anciens (WebView 61+), message « Mise à jour nécessaire » si le moteur est trop vieux. Ne pas utiliser sur les TV Android qui fonctionnent avec Nidaa Autonome.

# Nidaa Autonome — écran de mosquée 100 % sans internet

APK Android TV / box Android. L'écran web Nidaa est **intégré dans l'APK** (`app/src/main/assets/www`) :
il s'affiche dès la première ouverture, sans aucune connexion. Tous les accès à internet sont refusés.

Les horaires, annonces, messages flash, thème et mise en page arrivent **uniquement par clé USB** :
1. Back-office → Écrans → **Préparer la clé USB** → fichier `nidaa-<mosquée>.nidaa`.
2. Copier le fichier à la racine de la clé (ou dans un dossier `Nidaa`).
3. Brancher la clé sur la box : « Mise à jour terminée », puis l'écran de la mosquée.
   Si la lecture automatique est refusée : appui long sur OK → « Importer depuis une clé USB ».

Identifiant d'application : `dj.nidaa.tv.autonome` (peut cohabiter avec l'appli Nidaa connectée).

Mettre à jour l'écran intégré : remplacer le dossier `app/src/main/assets/www` par le contenu du zip
`nidaa-ecran-cloudflare.zip` puis réappliquer `config.js` et `autonome.js` de ce dossier
(et la ligne `<script src="/autonome.js"></script>` dans `index.html`).
