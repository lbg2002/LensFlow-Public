package dev.lensflow.app

/** Version our own disclosure. Changes to the disclosure must require a fresh opt-in. */
internal object AcePrivacyPolicy {
    const val NOTICE_REVISION=2
    const val PREF_KEY="ace-sdk-privacy-notice-revision"
    const val SEEN_KEY="ace-sdk-privacy-notice-seen"
    const val PRIVACY_URL="https://www.insta360.com/support/supportcourse?post_id=20166"
    const val DISCLOSURE="在相机页连接或重连时，使用附近设备权限通过蓝牙查找 Ace Pro，临时读取热点信息并请求系统连接，不保存 Wi-Fi 密码。Android 12 需位置权限用于附近设备发现。完整双相机版选用影石（Arashi Vision / Insta360）Camera SDK，仅用于影石无线相机只读连接及素材管理。影石 SDK 在取得同意后可能按官方隐私政策处理设备唯一标识、关联 IP、SDK工具及服务的使用信息等，并在适用场景处理联系或身份资料。请阅读影石官方隐私政策，了解处理目的、范围与权利。LensFlow 无自建云或默认照片上传；只有您主动分享才向接收应用交付选择的素材，影石 SDK 自身的数据处理遵循其官方政策。LensFlow 不是影石/佳能官方应用，不代表厂家真机兼容认证。拒绝后仍可使用本地素材、通用 USB 或其他相机功能；可在设置撤回，撤回后停止影石无线会话。"

    fun allowed(edition:Boolean,sdkAvailable:Boolean,acceptedRevision:Int):Boolean =
        edition && sdkAvailable && acceptedRevision==NOTICE_REVISION
}
