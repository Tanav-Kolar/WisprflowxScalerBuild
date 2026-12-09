package app.showhow.sanitizer

/**
 * Shared app classification sets used by both [Sanitizer] and [app.showhow.JsonFlowSource].
 *
 * NEEDS CLARIFICATION: verify each package id on the Play Store before release; do not assume OEM variants.
 */
object AppLists {
    /**
     * Apps where Showhow provides zero guidance and the sanitizer emits [SanitizeResult.Blocked].
     * Covers Indian UPI/banking/wallets, password managers, authenticators, and system package installers.
     */
    val BLOCKED_PACKAGES: Set<String> = setOf(
        // Google Pay (India / Tez)
        "com.google.android.apps.nbu.paisa.user",
        // PhonePe
        "com.phonepe.app",
        // Paytm
        "net.one97.paytm",
        // BHIM UPI
        "in.org.npci.upiapp",
        // SBI YONO
        "com.sbi.lotusintouch",
        // SBI YONO Lite
        "com.sbi.SBIFreedomPlus",
        // HDFC Bank MobileBanking
        "com.snapwork.hdfc",
        // ICICI Bank iMobile Pay
        "com.csam.icici.bank.imobile",
        // Axis Mobile
        "com.axis.mobile",
        // Kotak Mahindra Bank
        "com.msf.kbank.mobile",
        // Bitwarden Password Manager
        "com.x8bit.bitwarden",
        // 1Password
        "com.onepassword.android",
        // LastPass
        "com.lastpass.lpandroid",
        // Google Authenticator
        "com.google.android.apps.authenticator2",
        // Google system package installer
        "com.google.android.packageinstaller",
        // AOSP system package installer
        "com.android.packageinstaller",
    )

    /**
     * Personal-content apps (messaging, contacts, dialer, gallery, email, SMS) where
     * clickable items inside scrollable containers have their labels replaced by <ITEM_k>.
     */
    val PERSONAL_CONTENT_PACKAGES: Set<String> = setOf(
        // WhatsApp
        "com.whatsapp",
        // WhatsApp Business
        "com.whatsapp.w4b",
        // Telegram
        "org.telegram.messenger",
        // Signal
        "org.thoughtcrime.securesms",
        // Google Messages (SMS/RCS)
        "com.google.android.apps.messaging",
        // Samsung Messages
        "com.samsung.android.messaging",
        // AOSP Messaging
        "com.android.mms",
        // Google Contacts
        "com.google.android.contacts",
        // Samsung Contacts
        "com.samsung.android.app.contacts",
        // AOSP Contacts
        "com.android.contacts",
        // Google Phone / Dialer
        "com.google.android.dialer",
        // Samsung Dialer
        "com.samsung.android.dialer",
        // AOSP Dialer
        "com.android.dialer",
        // Google Photos
        "com.google.android.apps.photos",
        // Samsung Gallery
        "com.sec.android.gallery3d",
        // Gmail
        "com.google.android.gm",
        // Microsoft Outlook
        "com.microsoft.office.outlook",
    )
}
