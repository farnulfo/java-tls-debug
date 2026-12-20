# Fiche pratique — Diagnostic TLS avec Java 17

**Périmètre :** OpenJDK / Oracle JDK 17, fournisseur TLS SunJSSE, applications clientes ou serveurs HTTPS. Exemples pour Linux. Aucun changement du code applicatif ni recompilation nécessaires.

## 1. Choisir le mode de diagnostic

| Option JVM | Effet | Destination |
|---|---|---|
| Propriété absente | Pas de traces de debug JSSE | — |
| `-Djavax.net.debug=ssl,handshake` | Diagnostic du handshake TLS | stderr |
| `-Djavax.net.debug=ssl,handshake,trustmanager,keymanager` | Diagnostic TLS et gestion des certificats, notamment mTLS | stderr |
| `-Djavax.net.debug=ssl,record,plaintext` | Traces des enregistrements TLS, avec données en clair | stderr |
| `-Djavax.net.debug=all` | Diagnostic maximal, potentiellement sensible | stderr |
| `-Djavax.net.debug=` | Routage vers le logger `javax.net.ssl` | Backend de logging configurable |

**Point clé :** une valeur vide et une valeur explicite ne sont pas équivalentes. Le mode vide utilise `System.Logger` ; les valeurs explicites utilisent le mécanisme interne de JSSE qui écrit directement sur `System.err`. Préférer les options documentées à `=true`. Les catégories et la verbosité exacte peuvent varier selon la version corrective du JDK.

## 2. Diagnostic ponctuel, sans configuration de logging

```bash
java -Djavax.net.debug=ssl,handshake,trustmanager,keymanager \
     -jar application.jar \
     2> /var/log/monapp/tls-stderr.log
```

Créer au préalable le répertoire et lui attribuer des droits restrictifs pour le compte de service. Cette redirection capture **tout stderr**, pas uniquement les traces TLS. Les arguments `-D` doivent être placés avant `-jar`.

Pour examiner la chaîne de confiance PKIX plus finement, ajouter si nécessaire :

```text
-Djava.security.debug=certpath
```

Cette option distincte ajoute des traces de validation des certificats, généralement sur stderr. Elle n'est pas pilotée par le logger `javax.net.ssl`.

## 3. Isoler les traces TLS dans un fichier dédié (JUL)

Avec le backend standard du JDK, `System.Logger` s'appuie sur Java Util Logging (JUL). Le fichier par défaut est `$JAVA_HOME/conf/logging.properties`. Ne pas modifier ce fichier partagé : utiliser une configuration propre à l'application.

Exemple de fichier `/etc/monapp/logging-tls.properties` :

```properties
# Configuration générale JUL
handlers = java.util.logging.ConsoleHandler
.level = INFO
java.util.logging.ConsoleHandler.level = INFO
java.util.logging.ConsoleHandler.formatter = java.util.logging.SimpleFormatter

# Logger TLS : désactivé au démarrage, activable par JMX
javax.net.ssl.level = OFF
javax.net.ssl.handlers = java.util.logging.FileHandler
javax.net.ssl.useParentHandlers = false

# Fichiers de traces, avec rotation
java.util.logging.FileHandler.level = ALL
java.util.logging.FileHandler.pattern = /var/log/monapp/tls-%u-%g.log
java.util.logging.FileHandler.limit = 10485760
java.util.logging.FileHandler.count = 5
java.util.logging.FileHandler.append = true
java.util.logging.FileHandler.encoding = UTF-8
java.util.logging.FileHandler.formatter = java.util.logging.SimpleFormatter
```

- `useParentHandlers=false` évite la duplication sur la console JUL.
- Rotation de cinq fichiers par instance de handler, d'environ 10 Mio chacun ; `%g` est le numéro de génération et `%u` permet d'éviter certains conflits entre processus.
- Le niveau du handler reste `ALL` pour permettre une activation ultérieure du logger. `OFF` empêche l'émission initiale ; un fichier vide peut toutefois être créé à l'initialisation.
- Pour tracer dès le démarrage, remplacer `OFF` par `FINE` ou `ALL` selon le besoin. **Même `FINE` peut exposer des données en clair.**
- Ce fichier remplace la configuration JUL existante : fusionner les réglages si d'autres loggers sont déjà configurés. Les propriétés `FileHandler.*` concernent toutes les instances du handler standard créées avec ces paramètres.

Lancement :

```bash
java -Djavax.net.debug= \
     -Djava.util.logging.config.file=/etc/monapp/logging-tls.properties \
     -jar application.jar
```

`-Djavax.net.debug` sans signe `=` a le même effet. Vérifier que le répertoire est accessible en écriture au compte de service et n'est pas accessible aux utilisateurs non autorisés.

### Cheminement des traces

```mermaid
flowchart TD
    A[Application Java] --> B[SunJSSE : TLS]
    B --> C[Socket TCP : données chiffrées]
    B --> D[SSLLogger]
    D -->|Valeur explicite| E[stderr]
    D -->|Valeur vide| F[System.Logger : javax.net.ssl]
    F --> G[JUL, par défaut]
    G --> H[FileHandler : tls-*.log]
    A --> I[Log4j : logs applicatifs]
```

## 4. Activer ou désactiver à chaud avec JMX

Prérequis : application démarrée avec `-Djavax.net.debug=` et la configuration JUL précédente ; le logger `javax.net.ssl` doit être initialisé et visible dans JMX. Accès local autorisé au processus.

Identifier la JVM, puis démarrer si nécessaire l'agent de gestion local :

```bash
jcmd -l
jcmd <PID> ManagementAgent.start_local
jconsole <PID>
```

Exécuter ces commandes depuis un JDK approprié et sous le compte du processus (sous réserve des permissions et de la configuration Attach). JConsole nécessite un environnement graphique ; un client JMX autorisé peut aussi appeler les mêmes opérations. Il n'est pas nécessaire d'ouvrir un port JMX distant pour cette méthode locale.

Dans JConsole, onglet **MBeans** :

1. Ouvrir `java.util.logging` → `Logging`.
2. Consulter `LoggerNames` et vérifier la présence de `javax.net.ssl`.
3. Utiliser `getLoggerLevel` pour connaître le niveau actuel.
4. Appeler l'opération `setLoggerLevel` avec les paramètres suivants :

| Paramètre | Activation | Désactivation |
|---|---|---|
| `loggerName` | `javax.net.ssl` | `javax.net.ssl` |
| `levelName` | `FINE` (ou `ALL`) | `OFF` |

Nom JMX complet : `java.util.logging:type=Logging`.

Puis reproduire l'incident et consulter les fichiers :

```bash
ls -lt /var/log/monapp/tls-*.log
```

À la fin du diagnostic, remettre le niveau précédent (`OFF` dans l'exemple) et vérifier que les traces cessent. La modification via JMX est en mémoire : elle n'est pas persistée dans `logging.properties`.

**Limites :** la propriété `javax.net.debug` est lue à l'initialisation de `SSLLogger` dans OpenJDK 17. Si elle était absente et que JSSE est déjà initialisé, il n'existe pas de commande JMX standard pour activer ce mécanisme rétroactivement. Il faut normalement redémarrer avec la propriété vide. Ce mode permet de changer le niveau de journalisation, pas de sélectionner séparément les catégories `handshake`, `record` ou `plaintext`. Il peut aussi conserver un surcoût même avec le logger désactivé.

## 5. Compatibilité avec Log4j et les serveurs d'applications

L'utilisation de Log4j pour les logs applicatifs ne modifie pas en elle-même l'implémentation TLS de JSSE. Avec le backend JUL standard, les deux circuits restent indépendants.

Vérifier néanmoins la présence d'un pont ou d'un backend spécifique :

- `log4j-jul` ou `-Djava.util.logging.manager=org.apache.logging.log4j.jul.LogManager` : JUL peut être routé vers Log4j.
- `log4j-jpl` : `System.Logger` peut être routé vers Log4j.
- Tomcat / JULI, ou autre serveur d'applications : configuration et gestion des handlers potentiellement différentes du JUL standard.

Si le logger `javax.net.ssl` est routé vers Log4j, utiliser le mécanisme de configuration et de gestion dynamique de Log4j plutôt que supposer que le fichier JUL ou le MBean standard pilote effectivement ces traces. Si le mode explicite est utilisé (`ssl,handshake`, etc.), ces ponts ne changent pas le routage direct vers stderr.

Pour vérifier les propriétés de démarrage (sortie pouvant contenir des informations sensibles) :

```bash
jcmd <PID> VM.command_line
jcmd <PID> VM.system_properties | grep -E '^(javax\.net\.debug|java\.util\.logging\.(manager|config\.file))='
```

L'absence d'une propriété de pont ne prouve pas l'absence d'un pont installé par le code ou par une dépendance. Si l'application utilise un autre fournisseur TLS, par exemple OpenSSL via Netty ou Tomcat Native, les options SunJSSE peuvent ne pas tracer les connexions concernées.

## 6. Que chercher dans les traces ?

| Symptôme | Éléments à examiner |
|---|---|
| Échec de négociation TLS | `ClientHello`, `ServerHello`, versions proposées et retenues, suites cryptographiques, alertes |
| Problème SNI / ALPN | Extensions `server_name`, `application_layer_protocol_negotiation` |
| Certificat serveur rejeté | `PKIX path building failed`, chaîne reçue, truststore, SAN et nom cible |
| mTLS en échec | `CertificateRequest`, sélection du certificat client et chaîne présentée, alertes éventuelles |
| Connexion interrompue | Alertes TLS, `close_notify`, EOF ; compléter avec une capture réseau autorisée |
| Besoin de voir le contenu HTTPS | Traces plaintext, uniquement sur environnement et données autorisés |

Les traces couvrent toutes les connexions SunJSSE concernées de la JVM, pas seulement une URL ou un serveur. Une connexion HTTP réutilisée peut ne pas déclencher de nouveau handshake : reproduire avec une nouvelle connexion si nécessaire.

Le contenu plaintext est un dump d'enregistrements TLS, pas un journal HTTP structuré : les données peuvent être fragmentées, compressées ou codées (notamment HTTP/2 et HPACK). La méthode ne nécessite ni proxy MITM ni modification du protocole TLS.

## 7. Précautions d'exploitation

- Commencer par un diagnostic ciblé `ssl,handshake` si un redémarrage est acceptable. Éviter le mode exhaustif sur des données réelles.
- Le mode à valeur vide ouvre toutes les catégories dans le code OpenJDK 17 consulté ; même une activation à `FINE` peut journaliser du plaintext, des jetons OAuth, des cookies ou d'autres secrets. Le niveau JUL n'est pas un filtre de sécurité par catégorie.
- Limiter la fenêtre de capture et le périmètre (idéalement une instance de diagnostic et des données de test), restreindre les droits, éviter la collecte automatique vers un outil central et supprimer les traces selon la politique de conservation.
- Surveiller le volume disque et le surcoût CPU/I/O. La rotation limite la taille des fichiers mais ne remplace pas les contrôles de sécurité et de rétention.
- Ne pas désactiver la vérification des certificats ou du nom d'hôte pour faire disparaître une erreur TLS.

## Références officielles

- [Oracle — Guide JSSE Java 17, section Debugging Utilities](https://docs.oracle.com/en/java/javase/17/security/java-secure-socket-extension-jsse-reference-guide.html)
- [Oracle — How to Enable Loggers Used in the JDK](https://ops.java/howto/articles/enable-loggers/)
- [OpenJDK 17u — Code source de SSLLogger](https://github.com/openjdk/jdk17u/blob/master/src/java.base/share/classes/sun/security/ssl/SSLLogger.java)
- [Oracle — JUL LogManager](https://docs.oracle.com/en/java/javase/17/docs/api/java.logging/java/util/logging/LogManager.html) et [FileHandler](https://docs.oracle.com/en/java/javase/17/docs/api/java.logging/java/util/logging/FileHandler.html)
- [Oracle — JMX Platform MXBeans](https://docs.oracle.com/en/java/javase/17/management/using-platform-mbean-server-and-platform-mxbeans.html) et [jcmd](https://docs.oracle.com/en/java/javase/17/docs/specs/man/jcmd.html)
- [Apache Log4j 2 — Installation et ponts de logging](https://logging.apache.org/log4j/2.x/manual/installation.html)

**Validation :** fiche fondée sur la documentation Java 17 et le code de la branche OpenJDK 17u. Les scénarios de démonstration JUL/JMX et de traces en clair ont été testés sur OpenJDK 17.0.21.1 ; les commandes spécifiques au serveur d'applications cible restent à valider. Valider en recette avec la distribution et la version corrective réellement déployées avant utilisation en production.
## Complément validé : dumps en clair avec JUL et JMX

Sur OpenJDK 17.0.21.1, SSLLogger transmet les dumps déjà formatés comme paramètres de LogRecord, mais sans placeholder dans le message. SimpleFormatter omet donc ces paramètres. Un Formatter JUL personnalisé qui restitue getParameters() permet de retrouver les données en clair et de conserver le pilotage JMX OFF/ALL. Voir TlsPlaintextFormatter.java, logging-plaintext.properties et README.md dans le mini-projet. Tous les paramètres JSSE peuvent contenir des données sensibles ; limiter strictement l'usage et protéger les traces.
