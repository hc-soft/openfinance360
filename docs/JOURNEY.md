# Journal de bord OpenFinance360

> Comment un classeur Excel personnel devient une application web open source, construite avec Claude comme binôme.
> Ce journal sert de matière première pour un article LinkedIn. Il est tenu à jour à chaque étape importante.

**Règles de ce journal**
- Aucune donnée financière réelle (montants, soldes) ni détail familial : seulement la démarche, les décisions et ce qu'on en retient.
- Une entrée par étape, dans l'ordre chronologique, avec le même plan : *contexte, ce qu'on a fait, décisions, livrables, ce que j'en retiens*.
- Les heures sont celles de Paris.

---

## Sommaire

| # | Date | Étape | Livrable |
| --- | --- | --- | --- |
| 0 | avant | Le point de départ : un classeur Excel et des scripts Python | – |
| 1 | 08/12/2026 | Revue de préparation : la spec est-elle prête ? | Rapport de revue |
| 2 | 08/12/2026 | Une vingtaine de décisions tranchées | Réponses d'Hervé |
| 3 | 08/12/2026 | Réécriture de la spec | `INITIAL-PROMPT.md` (PR 1) |
| 4 | 08/12/2026 | Corrections dans l'existant | Script Python corrigé |
| 5 | 08/12/2026 | Maquette cliquable de l'interface | Maquette validée |
| 6 | 08/12/2026 | Identité visuelle : le logo | `docs/brand/` |
| 7 | 08/12/2026 | Tout dans le dépôt, PR fusionnée | PR 1 fusionnée |
| 8 | 08/12/2026 | Lancement du développement et dépôt en privé | Fil de développement |
| 9 | 08/12/2026 | Documentation : README et ce journal | `README.md`, `docs/JOURNEY.md` |
| 10 | 09/12/2026 | Vidéo de démo de 5 minutes, testée à partir d'un seul prompt | [Vidéo](https://youtu.be/jDemi0ABl4g) (PR 5) |
| 11 | 14 au 24/12/2026 | Version 0.3.0 : 47 pull requests, une petite demande à la fois | [Notes de version](https://github.com/hc-soft/openfinance360/releases/tag/v0.3.0), `CHANGELOG.md` |
| 12 | 24/12/2026 | Nouvelle démo de 10 minutes, qui sert aussi de test | [Vidéo](https://youtu.be/NI2yhCQ3sVk), corrections (PR 73 à 75) |
| … | | *Étapes suivantes à ajouter ici* | |

---

## Étape 0 · Le point de départ

**Contexte.** Depuis plusieurs années, Hervé suit ses placements dans un classeur Excel, `Suivi patrimoine.xlsx`, complété par des scripts Python :
- des onglets Comptes, Supports (une « ligne » = un compte › un support, valorisé au cours ou au solde), Mouvements (versement, retrait, arbitrage, revenu, frais), Cours et historique des cours, Suivi quotidien, Plus-values, Paramètres, Plan DCA et des tableaux de bord ;
- un script qui pilote Excel, récupère les cours sur Yahoo Finance chaque jour et envoie un récapitulatif hebdomadaire par e-mail.

Ça marche, mais c'est fragile : un seul utilisateur, un fichier ouvert dans Excel qui bloque les scripts, des règles de calcul enfouies dans des formules, impossible à partager proprement.

**L'idée.** En faire une vraie application web, *OpenFinance360*, dans l'esprit de Finary : backend Kotlin / Spring Boot, frontend React, PostgreSQL, Docker. Avec un double objectif : un outil utile au quotidien, et un terrain d'apprentissage de Kotlin / Spring Boot et React.

**Premier jet.** Un dépôt GitHub avec un README et un premier `INITIAL-PROMPT.md` : le prompt destiné à faire générer l'application par une IA. Il décrivait l'idée générale (comptes, opérations, tableaux de bord, OAuth Google, Docker).

---

## Étape 1 · Revue de préparation : « est-ce que tout est OK pour créer l'application ? »

**Contexte.** Avant de lancer la génération du code, Hervé demande à Claude d'analyser `INITIAL-PROMPT.md` *et* le classeur Excel avec ses scripts (lus directement sur son PC via l'accès dossier de Claude), puis de dire ce qui manque ou ce qui est faux.

**Ce qu'on a fait.** Claude a croisé la spec et le classeur, puis produit une [revue de préparation](https://claude.ai/artifact/BC6kiHTkewcdboZpmLsxVP) sous forme de page web. Verdict : *pas encore prêt à générer*.

**Ce que la revue a trouvé.**
- **Un prompt générique face à un classeur précis.** Le classeur applique des règles fines (versements nets vs apports externes, arbitrages internes, intérêts au jour près, relevés de solde) que le prompt ne mentionnait nulle part. Une IA aurait généré une application « plausible » mais fausse sur les calculs.
- **Des listes incohérentes** entre le prompt et le classeur : types de compte, classes d'actifs, types d'opération. Il fallait une table de correspondance (par exemple pour « Arbitrage » et « Revenu »).
- **Des erreurs dans les données** : des comptes rattachés au mauvais titulaire, des mouvements de livrets reconstitués « à vérifier », un onglet Relevés vide.
- **Un bug dans le script Python** sur les colonnes Livrets du suivi quotidien (voir étape 4).
- **Six décisions bloquantes** à prendre, chacune avec une recommandation : périmètre de la v1, titulaire distinct de l'utilisateur, calcul des intérêts, calcul de la performance, virements entre comptes, batch des cours en Kotlin ou en Python.

**Ce que j'en retiens.** Avant de faire écrire du code par une IA, lui faire *relire la spec contre la réalité* (ici, le classeur qui tourne déjà). C'est là que se cachent les vraies règles métier.

---

## Étape 2 · Une vingtaine de décisions tranchées

**Contexte.** Hervé répond point par point à la revue, en une seule réponse.

**Décisions principales.**

| Sujet | Décision |
| --- | --- |
| Rôle du classeur | Sert uniquement à déterminer les fonctionnalités ; ses données ne sont pas reprises pour l'instant |
| Périmètre v1 | Placements uniquement. Patrimoine complet (immobilier, prêts) en v2 / v3, plan DCA en v2, budget / impôts / salaire / projections en v3 / v4 |
| Multi-tenant | Toutes les données rattachées à un **workspace**, chacun avec son admin et ses paramètres |
| Titulaire | Le titulaire (owner) d'un compte est distinct de l'utilisateur connecté ; par défaut l'utilisateur courant, modifiable |
| Droits | Seul l'admin crée les comptes, le titulaire les modifie, droits `READ` / `WRITE` par compte |
| Opérations | « Opération » pour tout, relevés compris ; montants **signés** en base, saisie avec un montant positif et un sens Entrée / Sortie |
| Intérêts | Méthode **paramétrée par asset** : quinzaine pour les livrets, au jour pour les fonds euros, avec la notion de **date de valeur** |
| Gain sur période | Somme des gains quotidiens stockés dans l'historique |
| Performance | **Pondérée par le temps (TWR)**, pour ne pas être faussée par les gros versements |
| Virements | Deux opérations reliées par un identifiant de transfert |
| Batch des cours | En Kotlin (`@Scheduled`), plus de Python ; connecteur Yahoo derrière une interface de connecteurs |
| Authentification | Tous les fournisseurs OAuth, activés ou non dans les paramètres ; jeton adapté à une SPA |
| Langues | Anglais, français, espagnol, allemand, de façon générique, valeurs de listes traduites comprises |
| Devises | Devise par défaut + petite liste (€, £, $) ; multi-devise prévu mais hors v1 |
| Déploiement | On-premise avec Docker Compose en v1, PostgreSQL en conteneur ; cloud (Cloud Run) en v2 |
| Versions | Figées sur les dernières versions stables compatibles entre elles |
| Design | Moderne, façon Finary, et qui **ne ressemble pas à une interface générée par IA** |

Hervé a aussi posé trois questions ouvertes, auxquelles Claude a proposé une réponse :
- **Comment compter les retraits ?** Ils réduisent les versements nets de leur montant total (pratique de Finary et des courtiers) ; en complément, l'application calcule la part de plus-value de chaque retrait au prorata (règle fiscale de l'assurance vie).
- **Loyers de SCPI versés sur le fonds euros chaque trimestre ?** Une action « Revenu vers une autre ligne » : un dividende sur la SCPI (qui compte dans sa performance) puis un transfert lié vers le fonds euros (qui n'est donc pas compté comme un versement). Destination par défaut mémorisée, modèle trimestriel pré-rempli.
- **Deux champs pour la saisie des signes ?** Oui : un montant toujours positif et un bouton Entrée / Sortie, pré-réglé selon le type d'opération.

**Ce que j'en retiens.** La revue transforme un flou en une liste de questions fermées. Répondre à vingt questions précises prend un quart d'heure ; découvrir ces vingt sujets dans le code généré aurait pris des semaines.

---

## Étape 3 · Réécriture de la spec

**Ce qu'on a fait.** Claude a réécrit entièrement `INITIAL-PROMPT.md` en intégrant toutes les décisions, après avoir vérifié en ligne les versions stables du moment (Spring Boot 4.1, JDK 25, Kotlin 2.x, React 19, PostgreSQL 18, Node 24). Le tout dans une pull request (PR 1).

**Ce que contient la nouvelle spec.** Périmètre et feuille de route par version, stack figée, règles transverses (workspaces, utilisateurs / titulaires / permissions, authentification, i18n, devises, conventions de nommage, paramètres serveur et workspace, stratégie de tests), modèle métier détaillé (types de compte, classes d'actifs, assets, positions, intérêts, opérations et leurs effets, définitions des gains et de la performance, historique quotidien), API, écrans, et un **ordre de réalisation en 9 étapes**.

**Ce que j'en retiens.** Le prompt initial n'est pas un texte qu'on écrit une fois : c'est un document de conception qu'on fait mûrir avec l'IA, en le confrontant à l'existant.

---

## Étape 4 · Corrections dans l'existant

**Ce qu'on a fait.**
- Le script Python a été corrigé : il rangeait la valeur des livrets dans la colonne « Valeur » (au lieu des seuls placements) et laissait vides les colonnes de détail. L'original a été archivé avant correction.
- Claude a **rectifié sa propre revue** : ce qu'il avait d'abord décrit comme un double comptage était en fait un mauvais rangement des colonnes.
- Les titulaires erronés ont été corrigés dans le classeur en ne modifiant que les cellules concernées, sans passer par Excel, pour ne pas casser la requête Power Query ni les mises en forme. Une copie a été archivée avant.

**Ce que j'en retiens.** Demander à l'IA de corriger l'existant, oui, mais avec des sauvegardes et en vérifiant ce qu'elle annonce. Elle s'est corrigée elle-même quand le code a contredit son analyse.

---

## Étape 5 · Maquette cliquable de l'interface

**Contexte.** Hervé voulait voir l'interface avant de lancer le développement, avec un style moderne façon Finary et surtout pas « fait par une IA ».

**Ce qu'on a fait.** Claude a produit une [maquette cliquable](https://claude.ai/artifact/KX5Pmzz27WYYGrAoXoACUC) avec deux écrans :
- le **tableau de bord global** : sélecteur de période fonctionnel, chiffres clés, valeur vs versements nets, gains par période, répartition par classe, valeur et gain par position ;
- le **détail d'un compte** : chiffres clés, positions, dernières opérations, formulaire de saisie avec montant + Entrée / Sortie, date d'opération et date de valeur.

Partis pris : fond blanc cassé, séparateurs fins plutôt que des cartes, une seule couleur d'accent, chiffres en police tabulaire (Inter), vert et orange uniquement pour les gains et pertes, toujours avec signe et flèche. Montants fictifs.

La règle « ne doit pas ressembler à de l'IA » a été écrite noir sur blanc dans la spec, avec la liste de ce qu'il faut éviter : dégradés violets, glassmorphism, icônes emoji, cartes lumineuses, ombres lourdes, textes « ✨ ».

**Décision.** Design v1 validé tel quel.

---

## Étape 6 · Identité visuelle : le logo

**Demande d'Hervé.** Un logo moderne, avec une sensation de mouvement, dans les tons bleus, qui évoque la finance, l'open source et la bourse.

**Ce qu'on a fait.** Quatre pistes présentées sur fond clair, fond sombre et en tailles favicon (48, 32, 16 px) :
- **A · Orbite ouverte** : un anneau 360° ouvert d'où s'échappe une courbe boursière ;
- **B · Chandeliers en élan** : trois chandeliers boursiers montants, inclinés vers l'avant, avec des traînées de vitesse ;
- **C · Cercle collaboratif** : un 360° en trois segments autour d'une tendance ;
- **D · Code et tendance** : des chevrons `< >` autour d'une flèche montante.

**Décision.** Hervé choisit **B** (Claude penchait pour A). La maquette est passée aux couleurs du logo : marine `#0B2545`, cobalt `#1D5FD8` en accent, ciel `#5AA9F0` ; Inter pour l'interface, Space Grotesk pour le wordmark *Open**Finance**360*.

**Ce que j'en retiens.** Proposer plusieurs pistes visibles côte à côte, dans leurs vrais contextes (clair, sombre, 16 px), rend le choix immédiat. Et la recommandation de l'IA n'est qu'un avis.

---

## Étape 7 · Tout dans le dépôt

**Ce qu'on a fait.** La PR 1 regroupe la spec réécrite, la charte (`docs/brand/` : symbole SVG clair et sombre, palette, typographies) et les sources de la maquette (`docs/design/mockup/`, avec un README des règles de design). Les retouches qu'Hervé avait faites directement sur `main` ont été fusionnées dans la branche. PR fusionnée dans `main` après validation d'Hervé.

**Ce que j'en retiens.** La conception vit dans le dépôt, à côté du futur code : spec, charte et maquette servent de référence au développement, humain ou IA.

---

## Étape 8 · Lancement du développement

**Ce qu'on a fait.**
- Le développement de la v1 est lancé dans un fil de travail dédié, en suivant l'ordre de la spec : structure du dépôt, Docker Compose et CI d'abord.
- Le dépôt est passé en **privé** le temps du développement. La confirmation d'identité GitHub est restée une action d'Hervé.

**En parallèle.** Ce journal et le README sont rédigés dans un autre fil, pendant que le code avance.

---

## Étape 9 · Documentation : README et journal

**Ce qu'on a fait.** Le README est réécrit à partir de la spec : présentation, fonctionnalités v1 et feuille de route, diagrammes d'architecture et de modèle de données (Mermaid), stack, installation prévue avec Docker Compose. Ce journal est créé pour garder la trace de la démarche.

---

## Étape 10 · Vidéo de démo de 5 minutes, testée à partir d'un seul prompt

**Contexte.** La version 0.0.1 tourne. Hervé veut montrer en 5 minutes ce que l'application sait faire, sans exposer ses vraies données. Toute la demande tient en un message :

> Réinitialise la BDD et ajoute des data fictives, 1 PEA, 2 Assurance Vie, un livret A avec pour chaque 2 ou 3 opérations, pour le PEA ajoute 1 ETF et 3 actions avec 2 ou 3 opérations chacune, l'Assurance vie 2 ETF (Monde et émergent) + fonds euro, avec un DCA de 500 € par mois ajouté depuis 1 an, au total patrimoine de 200 000 €, en trois fois sur le PEA, en DCA sur l'assurance (choisis la répartition), 5 000 puis 3 000 sur le Livret A. Utilise l'interface une fois tout ajouté, fais une vidéo présentant l'ajout de valeur, le DCA et un asset dans le PEA, affiche les dashboards et les listes. Le but est de montrer ce que l'appli peut faire en 5 minutes.

**Une question avant d'agir.** L'application tournait aussi dans le Chrome d'Hervé, sur son PC. Réinitialiser *sa* base est irréversible : Claude a posé la question (sa machine ou une copie) avant de toucher à quoi que ce soit. Hervé a choisi la copie ; sa base est restée intacte.

**Comment la démo a été testée, étape par étape.**

| Étape | Ce que Claude a fait | Ce que ça a vérifié ou révélé |
| --- | --- | --- |
| 1. Monter l'application | Build du backend (JDK 25), PostgreSQL et frontend dans son propre environnement, base vide, migrations Flyway | L'application s'installe à partir du dépôt seul ; le guide manquait d'un point (l'interface doit être ouverte sur `localhost`, sinon la règle CORS bloque la connexion) |
| 2. Traduire le prompt en données | Lecture du code de l'API (comptes, lignes, opérations, cours, taux, opérations récurrentes), puis un script qui remplit la base **uniquement via l'API**, comme le ferait un client | L'API suffit à tout saisir, sans SQL |
| 3. Contrôler les chiffres | Lecture des totaux par compte via l'API après chaque essai, ajustement des montants pour viser 200 000 € | Premier essai à 296 000 € : les taux étaient envoyés en pourcentage (2,5) alors que l'API attend une fraction (0,025). Après correction : 201 138 € |
| 4. Explorer l'interface | Captures de chaque écran en français, ouverture des formulaires pour repérer les champs | Les écrans répondent à la demande : tableaux de bord, listes, ajout de ligne, achat, ajout de cours, opérations récurrentes |
| 5. Écrire le scénario | Un script Playwright pilote l'interface comme un utilisateur : clics, saisie, survol des courbes, sous-titres et curseur visibles | Chaque action de la vidéo est une vraie saisie dans l'application, pas un montage |
| 6. Rejouer jusqu'à une prise propre | Quatre prises, base réinitialisée et données recréées à chaque fois, contrôle image par image | Prise 1 : un champ « Ligne » introuvable (son nom accessible inclut la valeur choisie). Prise 2 : la ligne Danone affichée à 0 € juste après l'achat (calcul en tâche de fond toutes les 5 s), scénario réordonné. Prise 3 : un sous-titre masquait la ligne montrée. Prise 4 retenue : 5 min 12 |

**Le bug trouvé.** En préparant le DCA, Claude a remarqué que confirmer une échéance récurrente sur un ETF enregistre le montant **sans la quantité de parts** : la ligne afficherait alors une perte. La vidéo ne confirme donc que les échéances du fonds euro, et la correction est traitée dans un fil séparé.

**Livrables.** La vidéo d'origine (https://youtu.be/jDemi0ABl4g), remplacée depuis par celle de l'étape 12, `scripts/demo/seed_demo.py` (données), `scripts/demo/record_demo.js` (vidéo), PR 5.

**Ce que j'en retiens.**
1. **Une démo scriptée est un test de bout en bout** : elle se rejoue à l'identique après chaque version, et l'écrire oblige à parcourir l'application comme un utilisateur. C'est comme ça que le bug du DCA est sorti.
2. **Contrôler les chiffres, pas seulement l'affichage** : le premier total, faux de près de 100 000 €, venait d'une erreur d'unité.
3. **L'IA demande avant l'irréversible** : réinitialiser une base est le genre d'action à faire valider, même quand le prompt le demande explicitement.

---

## Étape 11 · Version 0.3.0 : 47 pull requests, une petite demande à la fois

**Contexte.** La 0.2.0 (14 décembre) suivait des placements. En s'en servant, Hervé veut y retrouver tout son patrimoine : immobilier, prêts, comptes courants, budget, banques. Il n'y a pas de nouvelle grande spec : la version se construit par petites demandes successives.

**Ce qu'on a fait.**

| Thème | Contenu | PR |
| --- | --- | --- |
| Patrimoine net | Biens, locations, prêts et leurs changements ; vues nette, brute et financière | 43, 47, 51 |
| Projections | 4 scénarios, types d'actif prédéfinis, DCA par an, événements ponctuels, frais | 29, 30, 44, 45, 46, 57 |
| Comptes courants et budget | Solde prévisionnel, catégories et ventilation, tiers, RIB, import des catégories Money | 40, 41, 42, 63, 66 |
| Banques | Détection des doublons, connexion par Woob, solde de départ | 32, 35 à 39, 60, 72 |
| Saisie | Clavier, calculs dans le montant, recherche de catégorie | 62 |
| Graphiques et cours | Tendance réglable, zoom par sélection, période d'affichage | 53 à 56, 68 |
| Tableau de bord | Tableaux personnalisés, blocs masquables, gain en % du solde moyen | 67, 69, 70, 71 |
| Interface | Icônes, boutons toujours visibles, comptes à une seule ligne | 31, 48, 50, 58, 59, 61, 64, 65 |

**Comment : la même boucle à chaque fois.**
1. Une demande courte, sur un seul sujet, issue de l'usage réel.
2. Claude propose, pose une question quand le choix appartient à Hervé, puis réalise sur une branche au nom lisible.
3. Les tests automatiques et la ligne de CHANGELOG sont dans la même PR.
4. Hervé donne son accord avant la fusion.
5. L'essai dans l'application amène la demande suivante.

**Ce que les itérations ont changé.**
- **Un chiffre juste mais inutile** (PR 71) : le gain affichait plusieurs centaines de pour cent sur un livret en partie vidé. Il se rapporte maintenant au solde moyen, partout.
- **Un tableau mal compris** (PR 57) : dans les projections, un cumul était lu comme un montant annuel. Le tableau montre maintenant l'année, avec le cumul en dessous.
- **Une logique de développeur** (PR 72) : le rattachement bancaire demandait une ligne, alors qu'on pense en comptes. Il demande maintenant le compte.
- **Un essai abandonné** (PR 35, 37 puis 38) : le premier connecteur bancaire, Enable Banking, a été retiré et remplacé par Woob.

**Ce que j'en retiens.** L'IA va vite, mais c'est l'usage réel qui fait avancer le produit. Les trois premiers points n'étaient pas des erreurs de code : les tests passaient. Il fallait quelqu'un devant l'écran pour dire « ce chiffre ne me sert à rien ».

---

## Étape 12 · La démo de 10 minutes, qui sert aussi de test

**Contexte.** La vidéo de 5 minutes montrait la première version. Hervé en demande une nouvelle, d'environ 10 minutes, avec les mêmes données fictives, en profitant de l'enregistrement pour tester l'application.

**Ce qu'on a fait.**
1. Claude ajoute aux données de l'étape 10 un compte courant fictif, pour montrer le budget, puis écrit un scénario en 7 chapitres.
2. En le déroulant comme un utilisateur, il trouve **8 bugs**. Le plus grave : une opération saisie à une date future faisait afficher le compte à 0 €.
3. Cette première vidéo n'est pas publiée. Hervé demande les corrections, la version 0.3.0, puis une nouvelle prise.
4. Les bugs sont corrigés le jour même (PR 73 à 75), la 0.3.0 est publiée (PR 76), et la vidéo est réenregistrée sur cette version.

**Livrables.** `docs/demo/openfinance360-demo-0.3.0-fr.mp4` (en ligne sur YouTube : https://youtu.be/NI2yhCQ3sVk), scripts dans `scripts/demo/` (PR 77).

**Ce que j'en retiens.** Le constat de l'étape 10 se confirme : écrire une démo oblige à parcourir l'application de bout en bout, et montre ce que les tests automatiques ne voient pas.

---

## Étapes suivantes

*À compléter au fil du projet, en reprenant le plan : contexte, ce qu'on a fait, décisions, livrables, ce que j'en retiens.*

Jalons prévus par la spec (§7) :
1. Structure du dépôt, Docker Compose, CI
2. Schéma de base de données (Flyway) et listes traduites
3. Authentification, workspaces, utilisateurs, titulaires, permissions
4. Listes, assets, cours et connecteur Yahoo
5. Comptes, positions, opérations, transferts, taux
6. Moteur de calcul (valeur, intérêts, gains, TWR) et historique quotidien, avec le jeu de données de non-régression
7. API et interface des tableaux de bord
8. Import / export, e-mail hebdomadaire
9. Guide d'installation et script de sauvegarde

---

## Pour l'article LinkedIn

**Angle possible.** « De mon classeur Excel à une application open source : ce que j'ai appris en concevant avec une IA avant de coder. »

**Chiffres et faits marquants**
- Une vidéo de démo de 5 minutes produite à partir d'**un seul prompt** : données fictives, scénario, quatre prises, et un bug trouvé au passage.
- Revue, décisions, spec réécrite, maquette, logo et PR fusionnée : environ **une heure et demie**, en une seule après-midi.
- Une vingtaine de décisions prises sur des questions fermées, plutôt qu'un prompt vague.
- 4 pistes de logo, 1 choisie ; 2 écrans de maquette validés sans retouche.
- Zéro ligne de code applicatif avant que la spec soit solide.

**Leçons à mettre en avant**
1. **Faire relire la spec contre l'existant** avant de générer quoi que ce soit : les vraies règles métier sont dans le classeur, pas dans le prompt.
2. **Transformer le flou en questions fermées** avec une recommandation pour chacune : décider devient rapide.
3. **Le prompt est un document de conception** versionné dans le dépôt, pas un message jetable.
4. **Voir avant de coder** : maquette cliquable et logos dans leurs contextes réels.
5. **Écrire ce qu'on ne veut pas** (« ne doit pas ressembler à de l'IA ») est aussi utile que ce qu'on veut.
6. **Garder la main** : sauvegardes avant correction, vérification des affirmations de l'IA, les actions sensibles (visibilité du dépôt, fusion) restent validées par l'humain.

**Visuels possibles** : la vidéo de démo (`docs/demo/`), capture de la revue de préparation, tableau des décisions, maquette du tableau de bord, planche des 4 logos, diagramme d'architecture du README.
