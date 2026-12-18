import FirebaseAnalytics
import FirebaseCore
import FirebaseCrashlytics
import Foundation
import Shared

/// Crashlytics breadcrumbs and non-fatals plus Analytics events, when iosApp/GoogleService-Info.plist is present
/// (the iOS counterpart of app/google-services.json). Collection stays off until the user's
/// "Send crash reports and usage" setting turns it on; see Info.plist and Telemetry.setEnabled.
final class FirebaseTelemetry: TelemetryBackend {
    /// Firebase-backed telemetry, or nil when the app was built without a Firebase config.
    static func create() -> FirebaseTelemetry? {
        guard Bundle.main.path(forResource: "GoogleService-Info", ofType: "plist") != nil else {
            NSLog("PeakBud: Firebase is not configured; logging to the console only")
            return nil
        }
        FirebaseApp.configure()
        let info = Bundle.main.infoDictionary
        Crashlytics.crashlytics().setCustomValue(info?["CFBundleShortVersionString"] ?? "", forKey: "version")
        #if DEBUG
        Crashlytics.crashlytics().setCustomValue("debug", forKey: "build_type")
        #else
        Crashlytics.crashlytics().setCustomValue("release", forKey: "build_type")
        #endif
        return FirebaseTelemetry()
    }

    func setEnabled(enabled: Bool) {
        Analytics.setAnalyticsCollectionEnabled(enabled)
        Crashlytics.crashlytics().setCrashlyticsCollectionEnabled(enabled)
    }

    func log(message: String) {
        #if DEBUG
        NSLog("PeakBud: %@", message)
        #endif
        Crashlytics.crashlytics().log(message)
    }

    func event(name: String, params: [KotlinPair<NSString, AnyObject>]) {
        var parameters: [String: Any] = [:]
        for pair in params {
            guard let key = pair.first as String?, let value = pair.second else { continue }
            switch value {
            case let number as NSNumber where CFGetTypeID(number) == CFBooleanGetTypeID():
                parameters[key] = number.boolValue ? "true" : "false"
            case let number as NSNumber:
                parameters[key] = number
            default:
                parameters[key] = String(String(describing: value).prefix(100))
            }
        }
        Analytics.logEvent(name, parameters: parameters)
    }

    func error(where: String, error: KotlinThrowable) {
        NSLog("PeakBud: %@: %@", `where`, error.description())
        Crashlytics.crashlytics().log(`where`)
        let model = ExceptionModel(name: String(describing: type(of: error)), reason: error.message ?? `where`)
        let trace = error.getStackTrace()
        model.stackTrace = (0..<trace.size).compactMap { index in trace.get(index: index).map { StackFrame(symbol: $0 as String, file: "", line: 0) } }
        Crashlytics.crashlytics().record(exceptionModel: model)
    }

    func key(name: String, value: String) {
        Crashlytics.crashlytics().setCustomValue(value, forKey: name)
    }
}
