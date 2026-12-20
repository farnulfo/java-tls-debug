# Benchmark du debug TLS Java 17

OpenJDK 17.0.21.1, Ubuntu 24.04, 4 vCPU, G1GC, 256 Mio heap, serveur JSSE TLS 1.3 local indépendant, client séquentiel SSLSocket, HTTP/1.1 fixe (réponse de 1024 octets hors en-têtes). Certificat local explicitement approuvé, validation du nom d'hôte. A = debug absent, B = propriété vide + JUL OFF, C = propriété vide + JUL ALL + TlsPlaintextFormatter + FileHandler rotatif.

## Test A/B prolongé

Trois JVM distinctes par mode, ordre A/B/B/A/A/B. Par JVM : 20 000 échanges de chauffe et 40 000 mesurés sur une connexion persistante ; puis 250 connexions de chauffe et 500 mesurées (handshake TLS, GET, réponse, fermeture). Tickets serveur désactivés et session client invalidée ; la non-reprise n'a pas été vérifiée individuellement. Médiane des trois mesures, latences en microsecondes.

| Scénario | Mode | req/s | CPU µs/req | Allocations octets/req | P50 µs | P95 µs | P99 µs | GC |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| Persistant | A | 47681 | 20.25 | 2851 | 20.379 | 24.396 | 30.749 | 0 |
| Persistant | B | 47390 | 22.50 | 4042 | 20.620 | 25.899 | 32.101 | 1 |
| Nouvelle connexion | A | 446.277 | 2680 | 213663 | 2051.825 | 2770.590 | 5839.171 | 0 |
| Nouvelle connexion | B | 445.673 | 2780 | 248001 | 2082.203 | 2637.546 | 5227.491 | 1 |

Surcoût B : persistant +41,8 % d'allocations du thread client, +11,1 % CPU processus, -0,6 % de débit ; nouvelles connexions +16,1 % allocations, +3,7 % CPU, -0,1 % débit.

## Test initial A/B/C

Trois répétitions par mode ; 2000/3000 échanges (chauffe/mesure), 80/120 nouvelles connexions.

| Scénario | Mode | req/s | CPU µs/req | Allocations octets/req | P95 µs |
|---|---|---:|---:|---:|---:|
| Persistant | A | 41958 | 63.333 | 2976 | 31.771 |
| Persistant | B | 36737 | 73.333 | 4455 | 35.718 |
| Persistant | C | 2588 | 543.333 | 378939 | 425.113 |
| Nouvelle connexion | A | 306.144 | 7416.667 | 238892 | 5831.848 |
| Nouvelle connexion | B | 296.117 | 7583.333 | 272089 | 4456.426 |
| Nouvelle connexion | C | 211.096 | 10583.333 | 2468466 | 7913.080 |

## Reproduire

Dans ce dossier, lancer ./run-benchmark.sh (test court A/B/C) ou ./run-ab-long.sh (A/B prolongé). Les CSV results-initial.csv et results-ab-long.csv conservent les mesures. Les scripts écrivent des logs rotatifs contenant seulement le trafic synthétique.

## Limites

Allocations cumulées du thread client mesurées par com.sun.management.ThreadMXBean (pas le heap retenu ni toutes les allocations de la JVM) ; CPU du processus client via OperatingSystemMXBean (inclut JIT et GC). Pas de JFR dans ces essais. Serveur sur la même VM, un seul client, pas de réseau distant. Durées courtes, pas d'intervalle de confiance ; les résultats de débit/latence sont sensibles au JIT et à la charge de la VM. Les résultats du test court et du test prolongé ne doivent pas être comparés directement. Un test de charge représentatif en recette reste nécessaire avant généralisation à la production.
