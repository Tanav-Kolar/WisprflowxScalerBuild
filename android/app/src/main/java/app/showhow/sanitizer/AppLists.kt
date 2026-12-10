package app.showhow.sanitizer

import app.showhow.ElementMatcher
import app.showhow.Matcher
import app.showhow.ScreenSnapshot

/**
 * Rule for blocking a specific sensitive screen inside an otherwise-allowed app.
 */
data class ScreenBlock(
    val packageName: String,
    val anchor: ElementMatcher,
    val reason: String,
)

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

    /**
     * Screen-level blocks: a package is allowed up to a sensitive screen, then blocked when [anchor] matches.
     */
    val BLOCKED_SCREENS: List<ScreenBlock> = listOf(
        // DigiLocker document viewer: guidance works up to the document list, stops at the document itself.
        // NEEDS CLARIFICATION:
        // - human confirms this privacy rule
        // - human confirms DigiLocker's package id (e.g. "com.digilocker.android")
        // - human fills in the anchor from SHOWHOW_TREE dumps
        // ScreenBlock(
        //     packageName = "com.digilocker.android",
        //     anchor = ElementMatcher(viewId = "..."),
        //     reason = "digilocker_document",
        // ),
    )

    /**
     * Single source of truth for app- and screen-level blocks, shared by [Sanitizer] and [app.showhow.JsonFlowSource].
     */
    fun blockReason(
        screen: ScreenSnapshot,
        blockedPackages: Set<String> = BLOCKED_PACKAGES,
        blockedScreens: List<ScreenBlock> = BLOCKED_SCREENS,
    ): String? {
        if (screen.packageName in blockedPackages) return "blocked_package"
        for (block in blockedScreens) {
            if (screen.packageName == block.packageName && Matcher.findMatch(screen, block.anchor) != null) {
                return "blocked_screen:${block.reason}"
            }
        }
        return null
    }
}
