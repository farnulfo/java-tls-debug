# Synthèse — Diagnostic TLS dynamique sous Java 17

Expérimentation réalisée le 20 décembre 2026 sur un playground Linux Ubuntu 24.04, OpenJDK 17.0.21.1, 4 vCPU. Objectif : observer le trafic HTTPS d'une JVM sans modifier son code, avec activation et désactivation des traces à chaud, puis mesurer le coût du dispositif.

## 1. De eBPF à JSSE

Les uprobes eBPF peuvent observer des fonctions natives comme SSL_write et SSL_read d'OpenSSL : les données applicatives sont visibles avant chiffrement ou après déchiffrement. En revanche, avec le fournisseur SunJSSE d'un JDK standard, le protocole TLS est principalement implémenté en Java. Les méthodes interprétées ou compilées dynamiquement ne fournissent pas les mêmes symboles natifs stables. Observer les écritures sur la socket ne permet alors de voir que le trafic déjà chiffré. Une instrumentation Java ou les traces internes de JSSE sont plus adaptées.

## 2. Deux modes de javax.net.debug

| Configuration | Destination | Activation à chaud via JUL |
|---|---|---|
| Propriété absente | Pas de traces de debug JSSE | Non après initialisation de SSLLogger |
| `-Djavax.net.debug=ssl,handshake` | stderr | Non |
| `-Djavax.net.debug=ssl,record,plaintext` | stderr ; dumps hexadécimaux/ASCII | Non |
| `-Djavax.net.debug=` | System.Logger nommé javax.net.ssl, JUL par défaut | Oui |

La propriété est lue lors de l'initialisation de SSLLogger. Avec une valeur vide, on peut démarrer avec le logger JUL à OFF et un FileHandler à ALL, isolé dans un fichier rotatif, puis changer le niveau via le MXBean java.util.logging:type=Logging. Le client HTTPS ne change pas. L'outil TlsLogLevel utilise Attach et JMX local, sous réserve des permissions. Log4j peut cohabiter avec JUL, sauf configuration d'un pont ou d'un backend différent ; Tomcat JULI mérite une validation spécifique.

## 3. Pourquoi les données HTTP n'apparaissaient pas

Le mode explicite plaintext affichait bien le GET. Avec JUL à ALL et SimpleFormatter, seules les mentions Plaintext before ENCRYPTION / after DECRYPTION étaient visibles. Le bytecode de SSLLogger a confirmé que les dumps déjà formatés sont transmis comme paramètres de LogRecord, sans placeholder {0} dans le message. Le formatter standard ne les restitue donc pas.

Solution testée : TlsPlaintextFormatter.java ajoute explicitement record.getParameters() ; logging-plaintext.properties le sélectionne. Il doit être présent sur le classpath au démarrage (compilation ou JAR séparé). Aucun agent ni changement du code applicatif.

```bash
javac TlsPlaintextFormatter.java
umask 077
java -Djavax.net.debug= -Djava.util.logging.config.file=logging-plaintext.properties -cp . TlsDebugDemo.java
# Après un premier GET, dans un autre terminal :
java TlsLogLevel.java 12345 ALL
# Remplacer 12345 par le PID affiché, puis effectuer un deuxième GET.
grep -A 15 'Plaintext before ENCRYPTION' tls-dynamic-plaintext-0.log
java TlsLogLevel.java 12345 OFF
```

Test sur JDK 17 : fichier de 0 octet initialement, 237 578 octets après activation et nouvel appel, puis aucune augmentation après OFF et troisième appel. Trois réponses HTTP 200 en TLS 1.3. Les dumps contenaient GET / HTTP/1.1 et HTTP/1.1 200 OK. Il ne s'agit pas d'une reconstruction HTTP complète (fragmentation, HTTP/2, compression possibles).

## 4. Pourquoi OFF ne signifie pas zéro coût

Lorsque la propriété est présente et vide, SSLLogger.isOn reste vrai et les tests de catégories passent. Avant le contrôle isLoggable du backend, le code JSSE peut préparer des arguments : tableaux d'objets, chaînes, ByteBuffer.wrap/duplicate et ByteArrayInputStream. Le bytecode a confirmé ces opérations. À OFF, le dump hexadécimal, le formatter personnalisé et l'écriture des messages ne sont pas exécutés ; certaines allocations préparatoires peuvent néanmoins subsister. Le JIT peut en éliminer une partie.

### Résultats A/B prolongés (médiane de trois essais)

| Scénario | Indicateur | A : debug absent | B : debug OFF | Écart |
|---|---|---:|---:|---:|
| Persistant | Requêtes/s | 47 681 | 47 390 | -0,6 % |
| Persistant | CPU par requête | 20,25 µs | 22,50 µs | +11,1 % |
| Persistant | Allocations thread client / req. | 2 851 o | 4 042 o | +41,8 % |
| Nouvelle connexion | Requêtes/s | 446,3 | 445,7 | -0,1 % |
| Nouvelle connexion | CPU par requête | 2,68 ms | 2,78 ms | +3,7 % |
| Nouvelle connexion | Allocations thread client / req. | 213 663 o | 248 001 o | +16,1 % |

Sur le test court A/B/C, le mode ALL avec formatter et écriture disque a divisé le débit des connexions persistantes par environ 16 et multiplié le CPU par requête par 8,6 par rapport au mode A. Ne pas comparer directement les mesures des campagnes courte et prolongée.

Les allocations cumulées du thread client ne correspondent ni à la mémoire retenue ni à une fuite. Mesures via ThreadMXBean et OperatingSystemMXBean, pas JFR. Microbenchmark séquentiel sur loopback, serveur sur la même VM, durée limitée, pas d'intervalle de confiance. Voir [protocole et résultats](benchmark/RESULTATS.md) et les CSV. Les pourcentages ne sont pas transposables directement à une application de production.

## 5. Piste de recherche : invokedynamic et MutableCallSite

La conférence de Rémi Forax, *Java.lang.invoke: whisper to the JIT for speed gain* (Devoxx France 2018), et son projet beautiful_logger illustrent l'intérêt des sites d'appel dynamiques pour réduire le coût du logging désactivé après optimisation JIT.

Un MutableCallSite peut cibler un test constant false ou true, et permettre au JIT d'éliminer le bloc de logging lorsque la cible est stable. Une reconfiguration via setTarget et syncAll doit rendre la nouvelle cible visible et peut déclencher une désoptimisation/recompilation. Une cible no-op après évaluation des arguments ne suffit pas : il faut empêcher ou rendre éliminable leur construction. Le coût nul n'est pas garanti par la spécification ; il dépend du JIT, du code et du régime de chauffe.

Pour JSSE, un prototype pourrait placer le test dynamique avant la construction du buffer ou des arguments. Un simple Formatter ne peut pas résoudre ce problème dans le JDK actuel. Étape future (non implémentée) : comparer avec JMH un booléen volatile, un MutableCallSite et une référence sans logging, y compris les transitions ON/OFF et les allocations ; ensuite étudier la faisabilité d'une modification ou instrumentation JSSE.

## 6. Précautions

Les traces peuvent contenir des données personnelles, des jetons, des mots de passe et des secrets cryptographiques. Utiliser uniquement des données fictives ou un diagnostic autorisé et strictement borné. Restreindre les droits, la durée de capture, la rotation et la rétention. Ne pas centraliser ou publier ces traces ; ne pas désactiver la validation TLS. Le dépôt ne contient que le code, la documentation et les métriques du benchmark.

## Références

- [Oracle : JSSE Reference Guide, Java 17](https://docs.oracle.com/en/java/javase/17/security/java-secure-socket-extension-jsse-reference-guide.html)
- [OpenJDK 17u : SSLLogger.java](https://github.com/openjdk/jdk17u/blob/master/src/java.base/share/classes/sun/security/ssl/SSLLogger.java)
- [JDK 17 : MutableCallSite](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/invoke/MutableCallSite.html)
- [Rémi Forax : support de conférence](https://speakerdeck.com/forax/java-dot-lang-dot-invoke-whisper-to-the-jit-for-speed-gain)
- [beautiful_logger](https://github.com/forax/beautiful_logger)
