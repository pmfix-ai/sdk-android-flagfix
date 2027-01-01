# Eloko pour Android

Plugin Android au-dessus du [SDK Kotlin](https://github.com/pmfix-ai/sdk-kotlin-flagfix). Il ne parle pas un autre contrat HTTP. Il branche le client sur l’appareil.

- file et identité dans `filesDir/eloko/session.json`
- `ConnectivityManager` : pas d’envoi hors ligne, flush au retour du réseau
- `ProcessLifecycleOwner.onStop` : flush quand l’application passe en arrière-plan
- `ProcessLifecycleOwner.onStart` : rechargement des flags, puis flush

La clé attendue est une clé **client**. L’évaluation passe par `POST /api/v1/runtime/evaluate-public`.

Le code vit dans `src/main/kotlin/com/pmfixagency/eloko/android/ElokoAndroidSession.kt`. Ce dépôt n’est pas un module Gradle publié : il se compile dans l’application, avec le client Kotlin sur le classpath.

## Dépendances

```kotlin
dependencies {
    implementation("sn.pmfix:eloko-sdk-kotlin:0.1.0")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("org.json:json:20250107")
}
```

`eloko-sdk-kotlin` n’est pas sur Maven Central. L’installer depuis [sdk-kotlin-eloko](https://github.com/pmfix-ai/sdk-kotlin-flagfix) :

```bash
git clone https://github.com/pmfix-ai/sdk-kotlin-flagfix.git
cd sdk-kotlin-eloko
mvn install
```

Copier `ElokoAndroidSession.kt` dans les sources de l’application (le paquet reste `com.pmfixagency.eloko.android`), ou ajouter ce dossier comme source Kotlin du module `app`.

Ne pas ajouter en plus le JAR Java `eloko-sdk` : Android n’a pas `java.net.http`, et les deux clients ne doivent pas partager le classpath.

## Démarrage

```kotlin
val session = ElokoAndroidSession(
    context = this,
    clientKey = "ff_development_client-sdk.xxxx",
    apiHost = "https://api.eloko.app",
    defaultFlags = mapOf("beta_banner" to false),
)
session.start()
session.client.identify("user_123", mapOf("plan" to "pro"))
if (session.client.hasFeature("new_checkout")) {
    session.client.track("checkout_started", mapOf("productId" to "p1"))
}
```

`session.client` est un `ElokoClient` en mode `client`. `hasFeature` n’envoie pas d’exposition. `getExperimentFlag` envoie `$exposure` une fois si le sujet est dans l’expérience.

`session.stop()` retire le callback réseau, le cycle de vie, et appelle `shutdown()`.

## Réseau et threads

`start`, `identify`, `refreshFlags` et `flush` bloquent. Ne pas les appeler sur le thread principal. Le callback de cycle de vie appelle `flush` sur le thread qui notifie le lifecycle (souvent le thread principal). Pour un lot important, remplacer cet appel par un executor.

Hors ligne, la file reste dans `session.json`. Au retour du réseau, `setOnline(true)` relance l’envoi.

## Ce que le plugin ajoute, et ce qu’il ne fait pas

Il ajoute le disque, la connectivité et le cycle de vie. Il ne calcule pas les flags en local et n’ouvre pas de flux SSE. Le snapshot de flags n’est pas écrit sur disque. Au prochain `start`, les flags viennent de la gateway.

Le client Kotlin nu reste le bon choix pour un service JVM. Voir [sdk-kotlin-eloko](https://github.com/pmfix-ai/sdk-kotlin-flagfix).

## Questionnaires in-app

```kotlin
val session = ElokoAndroidSession(
    context = this,
    clientKey = "…",
    apiHost = "https://api.eloko.app",
    surveyOptions = SurveyOptions(locale = "fr"),
)
// start() fait des appels réseau : hors du thread UI
Executors.newSingleThreadExecutor().execute { session.start() }
```

- Le dialogue Eloko (`ElokoSurveyDialog`, vues natives, sans ressources XML) s’affiche dans l’activité au premier plan : une question par étape, consentement à la fin si la campagne le demande, fr / en / ar (RTL).
- L’écran courant est le nom de l’activité (`MainActivity`, `CheckoutActivity`…), comparé aux motifs « pages » de la diffusion. Avec Compose ou des fragments : `SurveyOptions(trackActivities = false)` puis `session.surveys?.setScreen("Checkout")`.
- Rendu maison : `SurveyOptions(dialog = false)` puis `session.surveys?.onSurvey { prompt -> … }` (voir le SDK Kotlin).
- Les questionnaires sont rechargés à chaque retour de l’application au premier plan.
