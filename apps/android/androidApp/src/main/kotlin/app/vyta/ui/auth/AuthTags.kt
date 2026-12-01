package app.vyta.ui.auth

/** Test tags of the auth screens: UI tests find nodes by these, never by Russian text. */
object AuthTags {
    const val WELCOME_INVITE = "welcome_invite"
    const val WELCOME_LOGIN = "welcome_login"

    const val LOGIN_EMAIL = "login_email"
    const val LOGIN_PASSWORD = "login_password"
    const val LOGIN_SUBMIT = "login_submit"
    const val LOGIN_EYE_HINT = "login_eye_hint"
    const val LOGIN_FORGOT = "login_forgot"
    const val LOGIN_NO_ACCOUNT = "login_no_account"
    const val LOGIN_BANNER = "login_banner"

    const val FLOW_INVITE = "flow_invite"
    const val FLOW_EMAIL = "flow_email"
    const val FLOW_SEND_CODE = "flow_send_code"
    const val FLOW_CODE = "flow_code"
    const val FLOW_RESEND = "flow_resend"
    const val FLOW_CHANGE_EMAIL = "flow_change_email"
    const val FLOW_CODE_RETRY = "flow_code_retry"
    const val FLOW_PASSWORD = "flow_password"
    const val FLOW_REPEAT = "flow_repeat"
    const val FLOW_SUBMIT_PASSWORD = "flow_submit_password"
    const val FLOW_DONE_LOGIN = "flow_done_login"
}
