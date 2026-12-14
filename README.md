# pdf-app
## Vérification de conservation V12 (contrôle quantitatif renforcé)

Les contrôles après sauvegarde et après copie exigent désormais une égalité exacte des nombres d'annotations, de dessins Ink et de surlignages attendus. Cela détecte aussi bien une perte qu'une duplication ou un ajout inattendu.

Limite connue : une égalité de compteurs ne prouve pas l'identité de chaque annotation (contenu, géométrie, auteur ou apparence), ni la conservation des formulaires, pièces jointes ou métadonnées. Ces contrôles sémantiques restent à réaliser. Cette version n'est pas compilée ni testée sur appareil.


## V13 — contrôle d'inventaire des annotations

En plus des nombres exacts, les circuits de préparation et de copie comparent maintenant, page par page, un inventaire multiensemble des annotations. La signature limitée comprend le sous-type, le contenu textuel et le rectangle (coordonnées arrondies au millième de point). Elle détecte notamment le déplacement d'une annotation vers une autre page, la disparition/remplacement d'une annotation ayant une signature différente, ainsi que les changements de texte ou de rectangle.

Limites explicites : cette empreinte ne compare pas l'auteur, la date, le nom interne, les drapeaux, la couleur, les listes de points Ink, les QuadPoints, les flux d'apparence (/AP), les ressources ni les dictionnaires complets. Deux annotations distinctes ayant les mêmes sous-type, contenu et rectangle peuvent être confondues. Ce contrôle est donc un filet supplémentaire, pas une preuve d'identité ni une garantie de conservation intégrale du PDF. Il reste à compiler et tester sur appareil avec des PDF contenant des annotations variées.


## V14 — présence des apparences normales des annotations

L'inventaire V13 inclut maintenant, pour chaque annotation et chaque page, un indicateur signalant la présence d'une apparence normale PDF (`/AP /N`), qu'elle soit un flux ou un dictionnaire d'états. La vérification détecte donc aussi la disparition ou l'apparition de cette apparence entre l'état contrôlé et le PDF rouvert.

Limite : ce contrôle vérifie uniquement la présence et le type général de `/AP /N`, pas le contenu du flux graphique, ses ressources, ses couleurs ou sa géométrie interne. Il ne prouve pas une conservation visuelle exacte. Les formulaires, pièces jointes et métadonnées restent à auditer séparément. Version non compilée et non testée sur appareil.

## V15 — protection des champs de signature

Le contrôle préalable des deux opérations de préparation (surlignage et dessin) vérifie désormais `getSignatureFields()` au lieu de `getSignatureDictionaries()`. Cela détecte également les champs de signature vides, qui ne contiennent pas encore de dictionnaire de signature et échappaient donc à l'ancien contrôle.

Par prudence, tout PDF contenant un champ de signature, même vide, est refusé pour ces opérations. Ce choix conservateur évite de réécrire un document dont la structure de signature n'a pas encore fait l'objet d'un inventaire et d'une vérification de conservation dédiés.

Cette étape ne constitue pas encore l'inventaire complet des formulaires AcroForm, des pièces jointes intégrées ou des métadonnées XMP. Aucun contrôle de ces éléments n'est ajouté dans cette version. Compilation et tests Android non réalisés dans cet environnement.

## V16 — correction du paquet source pour GitHub Actions

Correction de conditionnement : le workflow `.github/workflows/build.yml` extrait le module PDF personnalisé depuis `NasPDF-integre-poignees-goutte-test.zip`. L'archive V15 ne contenait pas ce ZIP à sa racine, ce qui aurait fait échouer l'étape d'extraction dans GitHub Actions avant la compilation. V16 réintègre le ZIP de bibliothèque correspondant à la base V14, sans remplacer les sources applicatives V15. Le workflow peut ainsi retrouver le fichier qu'il attend.

Cette correction ne change pas le code Kotlin ni les contrôles de protection des champs de signature introduits en V15. Elle ne constitue pas une compilation : Gradle/SDK Android ne sont pas disponibles dans cet environnement et aucun APK n'a été produit ou testé.

L'audit des formulaires ordinaires, des pièces jointes intégrées et des métadonnées reste à faire avant d'ajouter de nouveaux contrôles de conservation.


## V17 — inventaire comparatif des champs AcroForm

Ajout d'un inventaire sémantique limité des formulaires dans les quatre circuits de préparation et de copie (dessin et surlignage). La vérification compare la présence de l'AcroForm, les indicateurs NeedAppearances / SignaturesExist / AppendOnly, l'apparence par défaut, l'alignement par défaut, les indicateurs XFA et, pour chaque champ parcouru dans l'arbre, son nom complet, son type, sa valeur textuelle, son nom alternatif, son nom de correspondance et ses drapeaux. La comparaison est effectuée avant la sauvegarde puis après réouverture du PDF, et à nouveau après la copie vers la destination.

Limites : cet inventaire ne compare pas les flux d'apparence des widgets, les ressources du formulaire, les actions JavaScript, l'ordre de calcul, ni le contenu binaire du flux XFA. Les valeurs complexes/non textuelles peuvent être représentées de façon incomplète par getValueAsString(). Les pièces jointes intégrées et les métadonnées Info/XMP ne sont pas encore contrôlées. Il s'agit d'un contrôle supplémentaire, pas d'une preuve de conservation intégrale. Les PDF comportant des champs de signature restent refusés en amont.

API vérifiée sur la documentation PDFBox 2.0.27 : PDAcroForm.getFieldTree(), getNeedAppearances(), isSignaturesExist(), isAppendOnly(), hasXFA(), xfaIsDynamic(), getDefaultAppearance(), getQ(), et PDField.getFullyQualifiedName(), getFieldType(), getValueAsString(), getAlternateFieldName(), getMappingName(), getFieldFlags(). Compilation et tests Android non réalisés : Gradle et SDK Android ne sont pas disponibles dans cet environnement.

## V18 — inventaire comparatif des pièces jointes intégrées

Ajout d'un inventaire des pièces jointes référencées dans l'arborescence `EmbeddedFiles` du dictionnaire de noms du document, y compris les nœuds enfants, ainsi que des fichiers attachés par annotation sur les pages. Pour chaque entrée, le contrôle compare l'emplacement logique, le nom de fichier, la description et, lorsque disponibles, la présence du flux intégré, sa taille déclarée, son type MIME et son checksum PDF. Les variantes de flux F, UF, DOS, MAC et UNIX sont prises en compte. Le contrôle est effectué avant/après sauvegarde et après copie finale, dans les quatre circuits dessin/surlignage.

Limites importantes : ce fingerprint ne lit pas et ne calcule pas le hash des octets réels du flux joint ; si le PDF ne fournit pas de checksum ou une taille fiable, le contenu binaire n'est donc pas garanti identique. Les fichiers associés via les tableaux `/AF` du catalogue, des pages ou d'autres objets ne sont pas encore inventoriés séparément. Les métadonnées Info et XMP restent à contrôler. Les apparences de widgets, ressources de formulaires, actions et contenu binaire XFA ne sont pas couverts par l'inventaire V17 des formulaires. Aucun test de compilation ou sur appareil n'a été possible dans cet environnement (Gradle et SDK Android absents).

## V19 — inventaire des métadonnées Info et XMP

Ajout d'un contrôle comparatif des métadonnées du document dans les quatre circuits de préparation et de copie (dessin et surlignage). Le dictionnaire classique `/Info` est lu directement depuis le trailer afin de ne pas créer artificiellement un dictionnaire absent pendant l'inventaire. Les champs standards (titre, auteur, sujet, mots-clés, créateur, producteur, dates et état Trapped) ainsi que toutes les entrées présentes dans `/Info` sont comparés. Le flux XMP du catalogue est contrôlé séparément par empreinte SHA-256 de son contenu décompressé/logique.

La comparaison intervient avant/après sauvegarde et après copie finale. Elle détecte une disparition, une apparition ou une modification du contenu des métadonnées Info/XMP couvertes par ces inventaires. Elle ne compare pas l'organisation physique des objets PDF ni les octets compressés du flux XMP ; le hash porte sur les octets exposés par l'API de lecture du flux. Les métadonnées privées dans d'autres objets PDF et les associations de fichiers `/AF` ne sont pas encore couvertes. Les limites V17/V18 (apparences/widgets/XFA et contenu binaire des pièces jointes) restent présentes. Compilation et tests sur appareil non réalisés : Gradle et SDK Android ne sont pas disponibles dans cet environnement.

## V20 — fichiers associés et empreinte du contenu des pièces jointes

L'inventaire des pièces jointes a été renforcé : il examine désormais les tableaux `/AF` du catalogue, des pages et des annotations, en plus de l'arborescence `/EmbeddedFiles` et des annotations FileAttachment déjà couvertes. Pour chaque flux joint accessible, le contenu décodé est lu progressivement et résumé par SHA-256 ; le fichier complet n'est pas chargé en mémoire. Une erreur de lecture interrompt le contrôle au lieu de déclarer à tort le fichier identique. Les comparaisons existantes avant/après sauvegarde et après copie s'appliquent à cet inventaire enrichi.

Limites : les tableaux `/AF` placés sur des objets PDF arbitraires autres que catalogue/pages/annotations ne sont pas parcourus ; les structures de portefeuilles/collections PDF, les relations sémantiques `/AFRelationship` et les flux joints non exposés comme `PDEmbeddedFile` demandent encore un audit. Le SHA-256 porte sur le flux décodé (contenu logique), pas sur sa représentation compressée physique. Cette version n'a pas été compilée ni testée sur appareil ; les signatures d'API doivent être confirmées par le build Android.


## V21 — contrôle strict des spécifications /AF

Correction du contrôle des fichiers associés : les erreurs de lecture ou d'interprétation d'une entrée `/AF` ne sont plus absorbées et ne sont plus transformées en simple statut « non pris en charge ». Une entrée `/AF` présente mais d'un type autre qu'un tableau, une entrée vide ou une spécification impossible à interpréter interrompt désormais le contrôle et donc la sauvegarde protégée. Les spécifications simples (nom de fichier externe) sont distinguées des spécifications complexes ; elles sont inventoriées comme telles au lieu d'être rejetées par un cast trop restrictif. Les annotations FileAttachment utilisent également cette gestion commune.

Cette correction réduit le risque de faux succès lorsque l'inventaire est incomplet. Elle ne couvre toujours pas les associations `/AF` attachées à tout objet PDF arbitraire hors catalogue, pages et annotations, ni les structures Portfolio/Collection et les flux qui ne sont pas des `PDEmbeddedFile`. Le hash du contenu intégré porte sur le flux décodé. Compilation et tests Android non réalisés dans cet environnement.


## V22 — contrôle des apparences et ressources des formulaires

Ajout d'un inventaire comparatif des apparences des widgets AcroForm dans les quatre circuits de préparation et de copie (dessin et surlignage). Pour chaque widget de page, le contrôle couvre `/AP` (y compris les différents états), `/AS`, `/Rect`, `/MK`, `/BS`, `/Border`, `/DA`, `/DR` et les drapeaux visuels `/F`. Il remonte également les attributs hérités des champs parents (`/DA`, `/DR`, `/Q`, `/FT`, `/Ff`, `/V`, `/Opt`, `/MaxLen`, `/TI`). Les ressources par défaut `/DR` du formulaire et son entrée `/XFA` sont également inventoriées.

Les dictionnaires et tableaux COS sont parcourus récursivement ; les flux d'apparence et flux XFA accessibles sont hachés en SHA-256 à partir de leur contenu décodé, et leurs dictionnaires (dont `/Resources`) sont également comparés. Une erreur de lecture ou une structure anormalement profonde interrompt le contrôle au lieu de déclarer la conservation acquise.

Limites : ce contrôle compare les structures et flux accessibles par PDFBox, pas le rendu pixel à pixel. Il ne valide pas la fidélité visuelle des polices, des couleurs ou des ressources externes, ni toutes les actions JavaScript, calculs de champs, états d'interaction, structures XFA dynamiques et références d'objets physiques. Le contenu XFA est fingerprinté s'il est exposé sous forme de flux/tableau COS, mais Nas PDF ne modifie ni ne régénère le XFA. Les PDF avec champs de signature restent refusés. Cette version n'a pas été compilée ni testée sur appareil : Gradle et le SDK Android ne sont pas disponibles dans cet environnement.

## V23 — inventaire des actions et comportements interactifs

Extension du contrôle V22 pour couvrir les comportements PDF qui peuvent être associés au document et aux formulaires. L'inventaire compare désormais les entrées `/OpenAction` et `/AA` du catalogue, l'arborescence de noms `/Names/JavaScript`, l'ordre de calcul `/CO` de l'AcroForm, les actions `/A` et `/AA` des champs, les actions `/AA` des pages ainsi que `/A` et `/AA` de toutes les annotations (pas seulement les widgets). Les entrées d'action, leurs chaînes `/Next`, dictionnaires imbriqués et flux de script accessibles sont fingerprintés récursivement par la même routine COS, avec SHA-256 des flux décodés.

Les contrôles V22 déjà intégrés dans les quatre circuits dessin/surlignage (préparation et copie finale) utilisent le même inventaire étendu : toute différence d'action ou de script détectée entre l'état initial et le PDF rouvert interrompt la sauvegarde protégée. L'ordre de calcul des champs est également comparé.

Limites : il s'agit d'une comparaison structurelle des objets accessibles, pas d'une analyse de sécurité des scripts, ni d'une simulation de leur exécution. Les actions externes dont la cible dépend d'un système ou d'une ressource absente ne sont pas exécutées. Les références indirectes sont suivies par la routine COS et les cycles sont marqués, mais l'inventaire n'est pas une preuve d'identité binaire complète du fichier PDF. Aucun build Gradle/Android ni test sur appareil n'a été possible ici ; la compatibilité Kotlin/PDFBox doit encore être confirmée par GitHub Actions avant installation.


## V24 — inventaire de la navigation et des destinations PDF

Extension du contrôle structurel précédent pour couvrir les éléments de navigation qui peuvent être perdus ou modifiés lors d'une réécriture complète du PDF. L'inventaire compare désormais les signets et leur hiérarchie (`/Outlines`), les destinations explicites du catalogue (`/Dests`), l'arborescence des destinations nommées (`/Names/Dests`) et les étiquettes de pages (`/PageLabels`). Il compare également `/Dest` sur chaque annotation, notamment les liens internes, en plus des actions `/A` déjà contrôlées en V23.

Ces éléments sont ajoutés à `formAppearanceInventory`, qui est déjà capturé avant sauvegarde et vérifié après réouverture puis après copie finale dans les quatre circuits dessin/surlignage. Les destinations et arbres sont fingerprintés récursivement avec les objets COS et les flux accessibles, sans les modifier ni les exécuter.

Limites : il s'agit d'une comparaison structurelle, pas d'un test de navigation dans un lecteur PDF. Les destinations distantes, liens web, URI et actions externes ne sont pas suivis vers leurs ressources. Les annotations `/Dest` sont comparées par leur représentation COS, mais aucune validation de l'existence ou de la pertinence de chaque cible n'est effectuée. La routine ne garantit pas une identité binaire complète du document. Compilation Gradle/Android et tests sur appareil non réalisés dans cet environnement ; le build GitHub Actions doit confirmer la compatibilité avant toute installation.


## V25 — structures du document, PDF balisé, calques et annotations enrichies

Extension de l'inventaire structurel V24 dans les quatre circuits de préparation et de copie dessin/surlignage. Au niveau du catalogue, le contrôle compare maintenant aussi les éléments du PDF balisé (`/StructTreeRoot`, `/MarkInfo`), la langue (`/Lang`), les préférences d'affichage, le mode et la disposition de page, les fils d'articles, les calques optionnels (`/OCProperties`), ainsi que `/Perms`, `/Requirements` et `/Collection`.

Pour chaque page, il compare les propriétés de structure et de présentation `/StructParents`, `/Tabs`, `/UserUnit`, `/BleedBox`, `/TrimBox`, `/ArtBox`, `/Group`, `/PieceInfo`, `/Dur` et `/Trans`, en plus des actions `/AA` déjà suivies. Pour toutes les annotations, l'inventaire inclut maintenant notamment les quadrilatères, tracés Ink, couleur, opacité, date, auteur, nom interne, drapeaux, apparence de bordure, parenté/réponse, popup, association à la structure balisée et calque optionnel (`/QuadPoints`, `/InkList`, `/C`, `/CA`, `/M`, `/T`, `/NM`, `/F`, `/BS`, `/Border`, `/StructParent`, `/OC`, `/Popup`, `/IRT`, `/RT`).

Limites : il s'agit d'une comparaison récursive des objets COS exposés par PDFBox, pas d'une validation complète de conformité PDF/UA, d'un rendu visuel ni d'une preuve d'identité binaire. Les ressources de page et les flux de contenu de page ne sont pas ajoutés à cet inventaire afin d'éviter de hacher systématiquement toutes les polices et images du document ; les flux liés aux structures explicitement inventoriées sont fingerprintés par la routine existante. Les associations indirectes et structures non accessibles via les clés listées peuvent rester hors couverture. Le contrôle ne modifie ni n'exécute les actions. Aucun build Gradle/Android ni test sur appareil n'a été réalisé ; le projet doit être compilé et testé via GitHub Actions avant toute installation.

## V26 — correction du conditionnement de l'archive

Cette version reprend à l'identique les sources applicatives et les protections de la V25. Elle corrige uniquement le conditionnement : les copies de projets parasites présentes dans les répertoires `nested/` et `lib/` de l'archive V25 sont exclues. L'archive V26 contient un seul projet Android à sa racine, avec le workflow GitHub Actions et l'archive de la bibliothèque PDF personnalisée attendue par ce workflow.

Contrôles effectués : intégrité ZIP, présence des fichiers racine attendus, absence des répertoires dupliqués, et comparaison des fichiers sources applicatifs avec la V25. Aucun code Kotlin n'est modifié dans cette étape. Cela ne remplace pas une compilation : Gradle et le SDK Android ne sont pas disponibles ici, et aucun APK ni test sur appareil n'a été réalisé.


## V27 — protection du contenu réel et des ressources de page

Extension de l'inventaire V25 : pour chaque page, le contrôle compare maintenant le flux ou les flux `/Contents` (empreinte SHA-256 du contenu décodé), les ressources PDF effectives (`/Resources`, y compris lorsqu'elles sont héritées depuis l'arbre `/Pages`), ainsi que les valeurs effectives de `/MediaBox`, `/CropBox` et `/Rotate`. Cela complète les contrôles des annotations, des structures balisées, des calques et des propriétés de page déjà présents.

Cette extension vise à détecter une perte ou une modification du contenu graphique, des polices, images et autres ressources référencées par les pages, ainsi qu'un changement de géométrie ou de rotation qui pourrait altérer l'affichage. Les ressources peuvent contenir de nombreux flux (polices et images notamment) : le contrôle peut donc augmenter sensiblement le temps et la mémoire nécessaires sur de gros PDF. Les flux sont parcourus en lecture progressive pour le SHA-256, mais les signatures structurelles ne constituent toujours pas une preuve d'identité binaire ou de fidélité visuelle pixel à pixel.

V27 reprend le paquet propre V26 et modifie uniquement l'inventaire de protection des pages et ce README. Aucune compilation Gradle/Android ni aucun test sur appareil n'a été réalisé dans cet environnement ; il faudra valider la compilation via GitHub Actions avant toute installation.


## V28 candidate — gestures multi-touch en mode dessin (14 décembre 2026)

Modification proposée dans `DrawingPDFView.kt` : un contact reste réservé au dessin. Lorsqu’un deuxième doigt arrive, le trait en cours est annulé et la séquence multi-touch est transmise au `PDFView` parent afin que ses détecteurs natifs de pincement et de déplacement la traitent. Comme le premier `ACTION_DOWN` avait été consommé par le mode dessin, un `ACTION_DOWN` synthétique reprenant les coordonnées et le temps du premier contact est envoyé au parent avant le `ACTION_POINTER_DOWN`. La séquence reste déléguée jusqu’au `ACTION_UP` ou `ACTION_CANCEL` final, sans démarrer de trait parasite lorsqu’un doigt reste seul.

Le mode dessin conserve `setSwipeEnabled(false)` : dans le moteur intégré, `DragPinchManager.onScroll` autorise néanmoins `moveRelativeTo` lorsque `PDFView.isZooming()` est vrai, et `isZooming()` compare le zoom courant au zoom minimal. Le déplacement à deux doigts est donc prévu lorsque la page est agrandie ; le pincement utilise le `ScaleGestureDetector` natif.

**Statut :** archive candidate préparée et contrôles statiques effectués ; aucune compilation Android ni aucun essai sur appareil n’a été réalisé. Cette version ne doit pas être considérée comme validée avant compilation GitHub et essais sur téléphone (dessin simple, pincement, déplacement horizontal/vertical à zoom élevé, transitions de doigts, puis sauvegarde du dessin).

## V29 candidate — palette de couleurs du dessin libre

Ajout d'une première palette de sept couleurs dans le panneau « Outils d'annotation » (rouge, noir, bleu, vert, magenta, orange et violet). Le rouge reste la couleur initiale pour préserver le comportement actuel. Le choix s'applique uniquement aux nouveaux traits ; les traits déjà tracés gardent leur propre couleur, y compris pendant l'aperçu à l'écran.

La couleur du nouveau trait est transmise à l'annotation PDF Ink et à son apparence normale (`/AP /N`) lors de l'enregistrement, afin que la couleur reste visible dans les lecteurs PDF externes. Le zoom/pincement et le déplacement à deux doigts ne sont pas modifiés.

Périmètre volontairement limité : cette étape ajoute la palette prédéfinie uniquement. La pipette et la saisie d'une couleur personnalisée seront ajoutées dans des étapes séparées après validation de cette palette. L'épaisseur du trait reste inchangée. Candidate non compilée et non testée sur appareil dans cet environnement ; GitHub Actions et un test réel d'enregistrement/ouverture externe sont nécessaires avant validation.


## V30 candidate — couleur personnalisée (14 décembre 2026)

- Ajoute une saisie de couleur RVB au format hexadécimal (`#RRGGBB`) depuis le panneau d'annotation.
- Affiche un aperçu de la couleur et empêche l'application d'un code invalide.
- Applique la couleur choisie aux nouveaux traits via le mécanisme de couleur déjà validé en V29 ; les traits existants ne sont pas modifiés.
- La palette V29, le dessin à un doigt et les gestes multipoints V28 sont conservés sans modification.
- La pipette n'est pas incluse dans cette sous-étape : elle nécessite une méthode fiable d'échantillonnage des pixels rendus du PDF et sera traitée séparément après validation de la couleur personnalisée.
- Cette candidate n'a pas été compilée ni testée sur appareil dans cet environnement.
