// What AGP generates for buildFeatures.buildConfig (see the Android Studio project's
// app/build.gradle.kts). Soong doesn't generate BuildConfig. Keep VERSION_* in step with
// AndroidManifest.xml.
package com.chiller3.bcr;

public final class BuildConfig {
    public static final boolean DEBUG = false;
    public static final String APPLICATION_ID = "com.chiller3.bcr";
    public static final String BUILD_TYPE = "release";
    public static final int VERSION_CODE = 133133;
    public static final String VERSION_NAME = "2.8.r13.g2aaeb3b";
    public static final String PROJECT_URL_AT_COMMIT =
            "https://github.com/chenxiaolong/BCR/tree/2aaeb3b7012b022aab0f41913256efd9e40136e6";
    public static final String PROVIDER_AUTHORITY = APPLICATION_ID + ".provider";
}
