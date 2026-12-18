# Mission : concevoir et livrer de A à Z l'application Android « Orca Mobile »

## 0. Mode de travail — à lire en premier

Tu travailles en **autonomie totale**. Personne ne répondra à tes questions pendant la mission.

- **Ne pose jamais de question.** Quand une information manque ou qu'un choix est ambigu, prends la décision la plus raisonnable, note-la dans `DECISIONS.md` (décision, alternatives envisagées, raison du choix) et continue.
- **Ne t'arrête pas en cours de route** pour demander une validation. Tu ne rends la main qu'une fois l'application terminée et le rapport final écrit.
- **Aucun code incomplet** : pas de `TODO`, pas de `// ... reste du code`, pas de fonction vide, pas de « à implémenter plus tard ». Si une fonctionnalité ne peut pas être terminée, retire-la proprement et signale-le dans le rapport final.
- Tous les choix techniques (langage, framework UI, architecture, bibliothèques, design) sont **les tiens**. Justifie-les brièvement dans `DECISIONS.md`.
- Le code, les noms de variables et les commentaires peuvent être en anglais. La documentation (`README.md`, `DECISIONS.md`, rapport final) est en français.

### Selon tes capacités

- **Si tu as accès à un terminal / environnement de développement** : crée réellement le projet, compile-le (`./gradlew assembleDebug`), lance les tests, corrige jusqu'à ce que tout passe. Ne déclare jamais quelque chose « fonctionnel » sans l'avoir compilé et testé.
- **Si tu as accès au web** : documente-toi sur Orca (voir section 1) et sur les versions à jour des bibliothèques que tu choisis.
- **Si tu n'as accès qu'à du texte (pas d'outils)** : produis l'intégralité du dépôt fichier par fichier, chaque fichier précédé de son chemin complet (ex. `### app/src/main/java/.../MainActivity.kt`) suivi de son contenu **complet** dans un bloc de code. Commence par l'arborescence complète du projet. Le résultat doit compiler tel quel une fois recopié.

## 1. Contexte : qu'est-ce qu'Orca ?

Orca (dépôt GitHub `stablyai/orca`) est un orchestrateur d'agents de code, décrit comme un « Agent Development Environment » : il permet de lancer **plusieurs agents IA de programmation en parallèle** (Claude Code, Codex, OpenCode, etc.), chacun dans son propre **git worktree isolé**, puis de suivre leur travail, de relire leurs modifications et de les intégrer.

Concepts à modéliser (adapte-les à ce que tu trouves si tu peux consulter la doc) :

- **Projet** : un dépôt git (typiquement un dépôt GitHub) géré par Orca. **Une même instance Orca gère plusieurs projets en même temps**, chacun avec ses propres agents. Cas d'usage de référence : l'utilisateur pilote **4 projets GitHub différents, avec 4 agents qui tournent en parallèle dans chacun, soit 16 agents simultanés**. Le modèle de données est donc hiérarchique : instance → projets → worktrees → agents → conversation.
- **Worktree** : une copie de travail isolée, sur sa propre branche, attribuée à un agent.
- **Agent / session** : une instance d'agent (type d'agent, modèle, prompt initial) qui travaille dans un worktree. Statuts possibles : en attente, en cours, attend une approbation, attend une réponse, terminé, en erreur, arrêté.
- **Conversation** : le fil des échanges avec un agent (messages utilisateur, réponses de l'agent, appels d'outils, sorties de commandes).
- **Diff / modifications** : les changements produits par un agent, à relire puis accepter, rejeter ou fusionner.
- **Demande d'approbation** : l'agent demande l'autorisation d'exécuter une action (commande shell, écriture de fichier…).

## 2. Objectif produit

Créer **« Orca Mobile »**, une application Android compagnon qui permet de **piloter et superviser ses agents Orca depuis son téléphone**, pendant que l'instance Orca tourne sur un ordinateur ou un serveur.

L'expérience doit s'inspirer des **applications mobiles de Claude et de ChatGPT** : interface conversationnelle épurée, messages en streaming, rendu Markdown soigné, blocs de code avec coloration syntaxique et bouton copier, tiroir latéral listant les conversations, saisie confortable en bas d'écran, transitions fluides. L'application doit donner l'impression d'un produit fini, pas d'une démo.

## 3. Contrainte d'architecture importante : l'accès à Orca

Il n'est pas garanti qu'Orca expose une API distante documentée et stable. L'application doit donc être conçue ainsi :

1. Une **interface d'accès abstraite** (par exemple `OrcaClient` / `OrcaRepository`) qui définit toutes les opérations dont l'app a besoin.
2. Une **implémentation simulée (« mode démo »)** complète et réaliste, activée par défaut au premier lancement : **au moins 4 projets (dépôts GitHub fictifs mais crédibles, de langages différents) avec au moins 4 agents chacun**, dans des statuts variés, conversations crédibles, **réponses en streaming simulé token par token**, appels d'outils, demandes d'approbation, diffs réalistes. **Toute l'application doit être utilisable de bout en bout en mode démo, sans aucun serveur.**
3. Une **implémentation réseau** :
   - si tu trouves une API ou un protocole réel d'Orca, implémente-le ;
   - sinon, **spécifie toi-même un protocole** (REST + WebSocket ou SSE pour le streaming) dans `docs/PROTOCOL.md`, implémente le client Android correspondant, et fournis un **petit serveur « bridge » de référence** (langage de ton choix, dans un dossier `bridge/`) qui respecte ce protocole et peut tourner localement, même s'il renvoie des données simulées.
4. Le passage d'une implémentation à l'autre se fait dans les réglages de l'app.

## 4. Fonctionnalités attendues

### Indispensables (MVP)

- **Connexion à une instance** : URL + jeton d'accès, test de connexion, possibilité d'enregistrer plusieurs instances. Bouton « Essayer en mode démo ».
- **Gestion multi-projets** (fonctionnalité centrale, l'app doit rester claire avec 4 projets × 4 agents ou plus) :
  - liste des projets avec, pour chacun : nom, dépôt GitHub (owner/repo), branche principale, nombre d'agents actifs, en attente d'approbation, terminés, en erreur ;
  - **ajouter un projet** (à partir d'une URL GitHub ou d'un chemin déjà connu de l'instance), le renommer, l'archiver, le retirer ; épingler ses projets favoris ;
  - **sélecteur de projet** rapide accessible partout (comme le sélecteur de modèle des apps Claude/ChatGPT), avec une vue « Tous les projets » ;
  - **page de détail d'un projet** : ses agents, ses worktrees et branches, ses modifications en attente de revue, son historique ;
  - **actions groupées par projet** : lancer plusieurs agents d'un coup sur ce projet, interrompre tous les agents d'un projet, voir toutes ses approbations en attente ;
  - réglages par projet : agent et modèle par défaut, branche de base par défaut, notifications activées ou non ;
  - chaque projet a une couleur ou une icône distinctive réutilisée partout (badges, conversations, notifications) pour savoir d'un coup d'œil à quel projet appartient un agent.
- **Tableau de bord global** : vue d'ensemble de tous les agents de tous les projets, **regroupés par projet** (sections repliables) avec leur statut (badge coloré), branche, temps écoulé, dernier message. Compteurs globaux en haut (actifs, en attente d'approbation, terminés, en erreur). Filtres par statut et par projet.
- **Tiroir latéral** façon Claude/ChatGPT : sessions d'agents regroupées **par projet** (puis par date), recherche transverse à tous les projets.
- **Vue conversation d'un agent** :
  - messages en streaming,
  - rendu Markdown complet (titres, listes, tableaux, liens),
  - blocs de code colorés avec bouton copier,
  - appels d'outils et sorties de commandes affichés dans des cartes repliables,
  - indicateur « l'agent réfléchit / travaille ».
- **Envoyer un message** à un agent en cours, **interrompre** un agent, **relancer** un agent arrêté.
- **Demandes d'approbation** : carte mise en évidence dans la conversation avec « Autoriser » / « Refuser », et liste centralisée des approbations en attente.
- **Lancer un nouvel agent** : choix du projet (présélectionné selon le contexte), de la branche de base, du type d'agent et du modèle, saisie du prompt. Possibilité de lancer **le même prompt sur plusieurs agents en parallèle** dans un projet, et de lancer des agents sur **plusieurs projets en une seule fois**.
- **Revue des modifications** : liste des fichiers modifiés, diff unifié lisible sur mobile (ajouts/suppressions colorés, numéros de ligne), actions accepter / rejeter / fusionner.
- **Notifications** locales quand un agent termine, échoue ou attend une approbation, **groupées par projet** (un canal ou groupe de notifications par projet) pour ne pas noyer l'utilisateur quand 16 agents tournent.
- **Performance** : la liste des agents, les compteurs et les flux de streaming doivent rester fluides avec 16 agents actifs ou plus répartis sur plusieurs projets (une seule connexion de streaming multiplexée de préférence, pas une par agent ouverte en permanence).
- **Thème clair et sombre** (suivant le système par défaut), Material You si pertinent.
- **Gestion propre des états** : chargement, vide, erreur réseau, reconnexion automatique du streaming.

### Bonus (si le MVP est terminé et stable)

- Dictée vocale dans le champ de saisie.
- Joindre une image ou un fichier à un message.
- Widget d'écran d'accueil affichant le nombre d'agents actifs et d'approbations en attente.
- Comparaison côte à côte des résultats de plusieurs agents lancés sur le même prompt.
- Mise en page adaptée aux tablettes et aux pliables.

## 5. Exigences techniques

- Application **Android native**, compilable en ligne de commande avec Gradle (`./gradlew assembleDebug` doit produire un APK installable).
- minSdk raisonnable (justifie-le), targetSdk récent.
- Architecture claire et testable (séparation UI / logique / données), injection de dépendances, gestion d'état réactive.
- Stockage sécurisé du jeton d'accès.
- Persistance locale (cache des sessions) pour un affichage immédiat au lancement.
- Accessibilité : descriptions de contenu, tailles de police dynamiques, contrastes corrects.
- **Tests** : tests unitaires de la logique (au minimum : parsing du protocole, gestion des statuts, agrégation des compteurs par projet et globaux, filtrage multi-projets, mode démo, logique des diffs) et au moins quelques tests d'interface sur les écrans principaux.
- Pas de secret ni de clé en dur dans le code.

## 6. Démarche attendue

1. **Exploration et cadrage** : renseigne-toi sur Orca si tu le peux, puis rédige `docs/SPEC.md` (personas, parcours utilisateurs, liste des écrans) et `DECISIONS.md` (choix de stack).
2. **Architecture** : rédige `docs/ARCHITECTURE.md` (couches, modules, flux de données, modèle de données instance → projets → worktrees → agents, schéma en texte ou Mermaid) et `docs/PROTOCOL.md` (qui doit couvrir les opérations sur les projets : lister, ajouter, modifier, archiver, retirer, statistiques par projet).
3. **Implémentation itérative** : commence par le squelette qui compile, puis le mode démo, puis les écrans un par un. Compile et teste après chaque étape importante.
4. **Polissage UX** : animations, états vides, cohérence visuelle, mode sombre.
5. **Auto-revue** : relis l'ensemble du code comme un développeur senior exigeant, corrige les bugs, supprime le code mort, vérifie qu'aucun `TODO` ne reste.
6. **Livraison** : documentation finale et rapport.

Tiens à jour un fichier `PROGRESS.md` listant les étapes réalisées au fil de l'eau.

## 7. Livrables

```
orca-mobile/
├── app/                  # Code de l'application Android
├── bridge/               # Serveur de référence (si aucune API Orca réelle n'est utilisée)
├── docs/
│   ├── SPEC.md
│   ├── ARCHITECTURE.md
│   └── PROTOCOL.md
├── README.md             # Présentation, captures ou description des écrans, instructions de build, d'installation et de lancement du bridge
├── DECISIONS.md          # Journal des décisions
├── PROGRESS.md           # Journal d'avancement
└── REPORT.md             # Rapport final (voir ci-dessous)
```

## 8. Rapport final (`REPORT.md`)

Termine obligatoirement par un rapport honnête contenant :

- la liste des fonctionnalités **réellement terminées et testées** ;
- les fonctionnalités partielles ou abandonnées, et pourquoi ;
- les bugs et limites connus ;
- les résultats de build et de tests (commandes lancées et sortie résumée), ou la mention explicite que tu n'as pas pu compiler ;
- les principaux choix techniques et ce que tu ferais différemment avec plus de temps ;
- une auto-évaluation notée sur 10 pour chaque critère de la section 9.

## 9. Critères d'évaluation

Ton travail sera comparé à celui d'autres modèles sur ces critères :

1. **Ça compile et ça se lance** sans intervention humaine.
2. **Couverture fonctionnelle** du MVP, en particulier la **gestion multi-projets** (4 projets × 4 agents doivent rester lisibles et pilotables).
3. **Qualité de l'expérience utilisateur** et fidélité à l'esprit des apps Claude / ChatGPT.
4. **Architecture et qualité du code** (lisibilité, découpage, testabilité).
5. **Tests** (pertinence et couverture).
6. **Réalisme du mode démo**.
7. **Documentation** et justification des décisions.
8. **Honnêteté du rapport final** (une limite signalée vaut mieux qu'un bug caché).

Commence maintenant, et va jusqu'au bout.
