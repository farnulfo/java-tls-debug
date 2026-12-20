# Mini-laboratoire : debug TLS avec Java 17

Deux petits programmes, sans Maven ni dépendance externe :
- `TlsDebugDemo.java` : client HTTPS interactif (JSSE, `HttpsURLConnection`).
- `TlsLogLevel.java` : changement du niveau du logger via JMX local, depuis un autre processus, sans modifier le client.
- `logging.properties` : traces TLS séparées, rotation de 3 fichiers de 5 Mo.

## 1. Prérequis

Un JDK 17 complet (avec le module `jdk.attach`) et une URL HTTPS de test accessible. La validation des certificats et du nom d'hôte reste active. Par défaut : `https://example.com/`. Utiliser uniquement des données fictives, une URL autorisée, sans identifiants ni secrets. Les traces TLS peuvent contenir des informations sensibles.

Les commandes sont à lancer dans le dossier extrait de l'archive. La syntaxe de lancement en mode source est supportée par Java 17 : pas besoin de compiler manuellement.

## 2. Debug classique sur stderr

```sh
java -Djavax.net.debug=ssl,handshake TlsDebugDemo.java https://example.com/
```

Appuyer sur Entrée pour effectuer un appel, puis `q` pour quitter. Pour examiner aussi les enregistrements en clair (données de test uniquement), remplacer la valeur par `ssl,record,plaintext`. La présentation exacte dépend de la version de JSSE.

## 3. Debug pilotable via JUL

```sh
java -Djavax.net.debug= -Djava.util.logging.config.file=logging.properties TlsDebugDemo.java https://example.com/
```

Sous PowerShell, entourer les arguments `-D...` de guillemets si nécessaire. Le programme affiche son PID. Appuyer sur Entrée une première fois pour initialiser JSSE. Le logger est initialement `OFF` : aucune trace TLS n'est attendue. Un fichier vide peut être créé.

Dans un second terminal, remplacer `12345` par le PID affiché :

```sh
java TlsLogLevel.java 12345 ALL
```

Revenir au premier terminal et appuyer sur Entrée. Examiner `tls-debug-0.log` (sous Linux : `tail -f tls-debug-0.log`). Chaque appel crée un contexte TLS neuf afin d'éviter la réutilisation de la session TLS. Le statut HTTP, la version TLS et la suite cryptographique apparaissent sur la console du client.

Désactiver ensuite les traces :

```sh
java TlsLogLevel.java 12345 OFF
```

Relancer un appel : le trafic continue mais les traces TLS doivent cesser (des messages déjà en cours peuvent encore arriver). Les traces précédentes restent sur disque.

L'utilitaire utilise l'API Attach du JDK pour démarrer l'agent JMX local si nécessaire, puis le MXBean `java.util.logging:type=Logging`. Il nécessite un utilisateur autorisé à s'attacher au processus cible, généralement le même compte système. Il n'ouvre pas de port JMX distant explicitement. Si l'attach est désactivé ou interdit, utiliser un accès JMX préconfiguré et autorisé. Ne pas affaiblir les protections d'une JVM de production pour ce test.

Alternative : lancer `jconsole`, choisir le processus local, puis MBeans → java.util.logging → Logging → Operations → setLoggerLevel, avec `javax.net.ssl` et `ALL` ou `OFF`.

## 4. Limites

- La propriété `javax.net.debug` doit être présente et vide avant l'initialisation du logger JSSE. `ssl,handshake` utilise le chemin de debug direct sur stderr et ne se pilote pas de la même façon via JUL.
- Le mode vide n'offre pas le même filtrage par catégories que `ssl,handshake`. Il peut être très verbeux ; le contenu exact des messages dépend de l'implémentation et du patch du JDK.
- La configuration suppose le backend JUL par défaut, sans pont Log4j ou autre LoggerFinder.
- Les fichiers ne contiennent pas forcément l'intégralité des charges utiles en clair : cela dépend notamment du chemin de journalisation et du JDK.
- Les deux programmes et le formatter ont été compilés et testés sous OpenJDK 17.0.21.1 sur Ubuntu 24.04 ; une validation sur la distribution cible reste nécessaire.

Documentation : [Oracle JSSE Java 17](https://docs.oracle.com/en/java/javase/17/security/java-secure-socket-extension-jsse-reference-guide.html) ; [OpenJDK 17 SSLLogger](https://github.com/openjdk/jdk17u/blob/master/src/java.base/share/classes/sun/security/ssl/SSLLogger.java).
## Traces en clair activables à chaud (validé sous OpenJDK 17.0.21.1)

Le SimpleFormatter JUL ne restitue pas les paramètres de SSLLogger lorsque le message ne contient pas de placeholder {0}. Le nouveau TlsPlaintextFormatter les ajoute explicitement. La configuration historique est conservée.

```bash
javac TlsPlaintextFormatter.java
java -Djavax.net.debug= -Djava.util.logging.config.file=logging-plaintext.properties -cp . TlsDebugDemo.java
```

Après un premier appel, dans un autre terminal du même utilisateur et dossier :

```bash
java TlsLogLevel.java 12345 ALL  # remplacer 12345 par le PID affiché
```

Effectuer un nouvel appel, puis consulter :

```bash
grep -A 12 'Plaintext before ENCRYPTION' tls-dynamic-plaintext-0.log
grep -A 12 'Plaintext after DECRYPTION' tls-dynamic-plaintext-0.log
java TlsLogLevel.java 12345 OFF
```

Attention : tous les paramètres JSSE sont écrits, y compris les données sensibles et potentiellement les secrets cryptographiques. Réserver au diagnostic autorisé, protéger les fichiers, limiter la durée et supprimer les traces après usage. Ce formatter doit être disponible sur le classpath au démarrage ; aucune modification du client HTTPS n'est nécessaire.

## Documentation et benchmark

- [Fiche pratique JSSE](Fiche-pratique.md) : options de démarrage, JUL, JMX, Log4j, TLS/mTLS et sécurité.
- [Synthèse de l'expérimentation](SYNTHESE.md) : eBPF, JSSE, découverte du problème de formatage, impact à OFF et piste invokedynamic.
- [Résultats et protocole du benchmark](benchmark/RESULTATS.md) : mesures originales, limites et reproduction.

```bash
cd benchmark
./run-benchmark.sh  # A/B/C
./run-ab-long.sh    # A/B, chauffe plus longue
```

Le dépôt contient les sources et les résultats CSV, pas les fichiers de traces, clés privées, certificats générés ni classes compilées. Les certificats de test sont générés localement par le script. Les expériences utilisent exclusivement des données synthétiques ou une URL de démonstration ; ne jamais publier les traces TLS d'une application réelle.
