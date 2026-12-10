import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// מפתח החתימה הקבוע (בלעדיו אי אפשר לעדכן גרסה מותקנת).
// במחשב: בתיקייה derech-signing שליד תיקיית הפרויקט (מחוץ לגיט). ב-GitHub: מהסודות של המאגר.
val signingDir = rootProject.file("../derech-signing")
val signingProps = Properties().apply {
    val f = File(signingDir, "signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val keystorePath: String? = System.getenv("DERECH_KEYSTORE")
    ?: File(signingDir, "derech.jks").takeIf { it.exists() }?.absolutePath
val keystorePassword: String? = System.getenv("DERECH_KEYSTORE_PASSWORD") ?: signingProps.getProperty("password")
val hasReleaseKey = keystorePath != null && !keystorePassword.isNullOrEmpty()

android {
    namespace = "com.derech.poc"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.derech.poc"
        minSdk = 29          // אנדרואיד 10
        targetSdk = 35
        // לפרסום גרסה חדשה: להעלות את שני המספרים, ולהריץ publish.bat
        versionCode = 16
        versionName = "0.16"
        // המאגר ב-GitHub שממנו האפליקציה בודקת עדכונים
        buildConfigField("String", "UPDATE_REPO", "\"as0583210-blip/derech\"")
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("derech") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = "derech"
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        // גם בגרסת הבדיקה: כיווץ הקוד והסרת משאבים שלא בשימוש, כדי שקובץ ההתקנה יהיה קטן
        debug {
            // אותו מפתח כמו בגרסת ההפצה, כדי שגם גרסה שנבנתה במחשב תותקן מעל גרסה מ-GitHub
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("derech")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (hasReleaseKey) "derech" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

// הבדיקות מריצות גם את הנסיעות המוקלטות שבתיקייה trips (ראה TripReplayTest).
// הן רצות בכל פעם, גם כשהקוד לא השתנה, כי אולי נוספו נסיעות או שונו ההגדרות.
tasks.withType<Test>().configureEach {
    outputs.upToDateWhen { false }
    systemProperty("derech.trips", rootProject.file("trips").absolutePath)
    systemProperty("derech.cities", file("src/main/assets/cities.txt").absolutePath)
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")

    testImplementation("junit:junit:4.13.2")
}
