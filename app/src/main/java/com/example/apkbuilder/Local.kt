package com.example.apkbuilder

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** التجميع المحلي: الأدوات في filesDir/tc بالشكل jdk/ و gradle/ و sdk/ */
object Local {
    fun tc(ctx: Context) = File(ctx.filesDir, "tc")
    fun java(ctx: Context) = File(tc(ctx), "jdk/bin/java")
    private fun ld(root: File) = listOf("libs", "jdk/lib", "jdk/lib/server").joinToString(":") { File(root, it).path }

    fun ready(ctx: Context) = java(ctx).exists() && File(tc(ctx), "gradle/lib").isDirectory

    private fun unzip(input: InputStream, dest: File) {
        val base = dest.canonicalPath
        ZipInputStream(input).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val f = File(dest, e.name)
                if (!f.canonicalPath.startsWith(base)) continue // حماية zip-slip
                if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { z.copyTo(it) } }
            }
        }
    }

    fun installToolchain(ctx: Context, url: String, log: (String) -> Unit) {
        val dest = tc(ctx); dest.deleteRecursively(); dest.mkdirs()
        log("تنزيل وفك الأدوات... (قد يستغرق وقتًا)")
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = true
        c.inputStream.use { unzip(it, dest) }
        dest.walkTopDown().filter { it.isFile }.forEach { it.setExecutable(true) }
        log(if (ready(ctx)) "تم تثبيت الأدوات ✓" else "تحذير: بنية الأرشيف ليست jdk/ gradle/ sdk/")
    }

    fun installToolchainFrom(ctx: Context, uri: Uri, log: (String) -> Unit) {
        val dest = tc(ctx); dest.deleteRecursively(); dest.mkdirs()
        log("فك الأدوات من الملف...")
        ctx.contentResolver.openInputStream(uri)!!.use { unzip(it, dest) }
        dest.walkTopDown().filter { it.isFile }.forEach { it.setExecutable(true) }
        log(if (ready(ctx)) "تم تثبيت الأدوات ✓" else "تحذير: بنية الأرشيف ليست jdk/ gradle/ sdk/")
    }

    fun licensed(ctx: Context) = File(tc(ctx), "sdk/licenses/android-sdk-license").exists()

    fun acceptLicenses(ctx: Context, log: (String) -> Unit) {
        val d = File(tc(ctx), "sdk/licenses"); d.mkdirs()
        File(d, "android-sdk-license").writeText("\n24333f8a63b6825ea9c5514f83c2829b004d1fee\nd56f5187479451eabf01fb78af6dfcb131a6481e\n84831b9409646a918e30573bab4c9c91346d8abd\n8933bad161af4178b1185d1a37fbf41ea5269c55\n")
        File(d, "android-sdk-preview-license").writeText("\n84831b9409646a918e30573bab4c9c91346d8abd\n504667f4c0de7af1a06de9f4b1727b84351f2910\n")
        log("تم قبول ترخيص Android SDK")
    }

    /** يستخدم إصدار Gradle المذكور في gradle-wrapper.properties للمشروع (ينزّله مرة واحدة) */
    private fun gradleHome(ctx: Context, proj: File, offline: Boolean, log: (String) -> Unit): File {
        val bundled = File(tc(ctx), "gradle")
        val url = File(proj, "gradle/wrapper/gradle-wrapper.properties").takeIf { it.exists() }
            ?.readLines()?.firstOrNull { it.trim().startsWith("distributionUrl") }
            ?.substringAfter("=")?.replace("\\", "")?.trim() ?: return bundled
        val ver = Regex("gradle-([0-9][^/]*?)-(bin|all)\\.zip").find(url)?.groupValues?.get(1) ?: return bundled
        val dir = File(tc(ctx), "gradle-$ver")
        if (File(dir, "lib").isDirectory) return dir
        if (offline) { log("Gradle $ver غير مثبت وخيار بدون إنترنت مفعّل؛ سيُستخدم Gradle المدمج"); return bundled }
        return try {
            log("تنزيل Gradle $ver (مرة واحدة، قد يستغرق وقتًا)...")
            val tmp = File(tc(ctx), "gdl").also { it.deleteRecursively(); it.mkdirs() }
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = true
            c.inputStream.use { unzip(it, tmp) }
            tmp.listFiles()!!.first { it.isDirectory }.renameTo(dir)
            tmp.deleteRecursively()
            dir
        } catch (e: Exception) { log("تعذر تنزيل Gradle: ${e.message}"); bundled }
    }

    fun importProject(ctx: Context, uri: Uri): File {
        val dir = File(ctx.filesDir, "project"); dir.deleteRecursively(); dir.mkdirs()
        ctx.contentResolver.openInputStream(uri)!!.use { unzip(it, dir) }
        val kids = dir.listFiles()!!
        return if (kids.size == 1 && kids[0].isDirectory) kids[0] else dir
    }

    fun build(ctx: Context, proj: File, offline: Boolean, release: Boolean, log: (String) -> Unit): File {
        val root = tc(ctx); val sdk = File(root, "sdk"); File(root, "home").mkdirs()
        val aapt2 = sdk.walkTopDown().firstOrNull { it.isFile && it.name == "aapt2" }
        File(proj, "local.properties").writeText("sdk.dir=${sdk.path}\n")
        // تعطيل lintVital في Release: ثقيل على الهاتف ويُفشل البناء لأسباب لا تخص الكود
        val init = File(root, "home/init.gradle")
        init.writeText("allprojects { tasks.configureEach { t -> if (t.name.startsWith('lintVital')) t.enabled = false } }\n")
        val gHome = gradleHome(ctx, proj, offline, log)
        val launcher = File(gHome, "lib").listFiles()!!.first { it.name.startsWith("gradle-launcher-") }
        val cmd = mutableListOf(java(ctx).path, "-Xmx1g", "-Djava.io.tmpdir=${ctx.cacheDir.path}", "-Duser.home=${File(root, "home").path}",
            "-cp", launcher.path, "org.gradle.launcher.GradleMain",
            if (release) "assembleRelease" else "assembleDebug", "--no-daemon", "-I", init.path, "-Dorg.gradle.appname=gradle",
            "-Dorg.gradle.jvmargs=-Xmx1g -Djava.io.tmpdir=${ctx.cacheDir.path} -Duser.home=${File(root, "home").path}")
        if (offline) cmd += "--offline"
        if (aapt2 != null) cmd += "-Pandroid.aapt2FromMavenOverride=${aapt2.path}"
        val pb = ProcessBuilder(cmd).directory(proj).redirectErrorStream(true)
        pb.environment().apply {
            put("JAVA_HOME", File(root, "jdk").path)
            put("LD_LIBRARY_PATH", ld(root))
            put("ANDROID_HOME", sdk.path); put("ANDROID_SDK_ROOT", sdk.path)
            put("GRADLE_USER_HOME", File(root, "gh").path)
            put("HOME", File(root, "home").path)
            put("TMPDIR", ctx.cacheDir.path)
            put("ANDROID_USER_HOME", File(root, "home/.android").also { it.mkdirs() }.path)
        }
        log("libs: " + (File(root, "libs").list()?.sorted()?.joinToString(", ") ?: "فارغ/غير موجود"))
        val p = pb.start()
        p.inputStream.bufferedReader().forEachLine(log)
        if (p.waitFor() != 0) error("فشل البناء (راجع السجل)")
        val v = if (release) "release" else "debug"
        val apk = proj.walkTopDown()
            .filter { it.extension == "apk" && "/outputs/apk/$v/" in it.path }
            .maxByOrNull { it.lastModified() } ?: error("لم يُنتَج ملف APK")
        val out = File(ctx.getExternalFilesDir(null), "app-$v.apk")
        if (release && apk.name.contains("unsigned")) sign(ctx, apk, out, log) else apk.copyTo(out, true)
        return out
    }

    private fun sign(ctx: Context, input: File, out: File, log: (String) -> Unit) {
        val root = tc(ctx); val ks = File(root, "home/release.jks")
        fun exec(vararg c: String) {
            val pb = ProcessBuilder(*c).redirectErrorStream(true)
            pb.environment()["JAVA_HOME"] = File(root, "jdk").path
            pb.environment()["HOME"] = File(root, "home").path
            pb.environment()["LD_LIBRARY_PATH"] = ld(root)
            val p = pb.start(); p.inputStream.bufferedReader().forEachLine(log)
            if (p.waitFor() != 0) error("فشل: ${c[0]}")
        }
        if (!ks.exists()) {
            log("إنشاء مفتاح التوقيع...")
            exec(File(root, "jdk/bin/keytool").path, "-genkeypair", "-keystore", ks.path, "-alias", "key",
                "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
                "-storepass", "android", "-keypass", "android", "-dname", "CN=APK Builder")
        }
        val jar = File(root, "sdk").walkTopDown().firstOrNull { it.name == "apksigner.jar" }
            ?: error("apksigner.jar غير موجود داخل sdk")
        log("توقيع APK...")
        exec(java(ctx).path, "-Duser.home=${File(root, "home").path}", "-Djava.io.tmpdir=${ctx.cacheDir.path}", "-jar", jar.path, "sign", "--ks", ks.path, "--ks-pass", "pass:android",
            "--key-pass", "pass:android", "--out", out.path, input.path)
    }

    fun clean(ctx: Context, log: (String) -> Unit) {
        File(tc(ctx), "gh").deleteRecursively()
        File(ctx.filesDir, "project").deleteRecursively()
        ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        log("تم مسح الكاش والمشروع. الأدوات ومفتاح التوقيع باقيان، والبناء القادم يحتاج إنترنت.")
    }
}
