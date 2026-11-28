# QIWI Maker — regras do R8 para o buildType "personal" (minify + shrinkResources).
# Princípio: manter só o que é acessado por reflexão/nome; o resto pode ser otimizado.

# ---- Atributos necessários para serialização, genéricos e stack traces legíveis
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod, Exceptions
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile

# ---- kotlinx.serialization (@Serializable no core/model e nos DTOs do slicer-client)
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class ** {
    public static ** INSTANCE;
}
-keepclassmembers class <1> {
    public static <1> INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.qiwi.q2.**$$serializer { *; }
-keepclassmembers class app.qiwi.q2.** {
    *** Companion;
}
-keepclasseswithmembers class app.qiwi.q2.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# DTOs do slicer-client e modelos do core (lidos/escritos por nome de campo)
-keep class app.qiwi.q2.slicer.remote.** { *; }
-keep @kotlinx.serialization.Serializable class app.qiwi.q2.model.** { *; }

# ---- Enums usados por nome (Room grava .name; DataStore/rotas leem valueOf/entries)
-keepclassmembers enum app.qiwi.q2.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
    public static kotlin.enums.EnumEntries getEntries();
}

# ---- Room (o plugin gera _Impl; entidades/DAOs acessados pelo gerado)
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-dontwarn androidx.room.paging.**

# ---- OkHttp / Okio
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn okio.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# ---- WebView: única ponte JS (blobs do navegador visível). A extração usa evaluateJavascript (sem ponte).
-keepclassmembers class app.qiwi.q2.android.catalog.** {
    @android.webkit.JavascriptInterface <methods>;
}

# ---- Coroutines
-dontwarn kotlinx.coroutines.debug.**

# ---- Estado salvo em rotas/Bundles (Parcelable/Serializable de Java)
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
}
