import type {AppStatus, DeviceInfo} from "../../types";

interface AppInstallProps {
    device: DeviceInfo | null;
    appsStatus: AppStatus;
    isLoading: boolean;
    onInstall: () => Promise<void> | void;
    onUpdate: () => Promise<void> | void;
    onNext: () => void;
}

function AppInstall({device, appsStatus, isLoading, onInstall, onUpdate, onNext}: AppInstallProps) {
    const needsShizuku = !appsStatus.shizuku;
    const needsNrfr = !appsStatus.nrfr.installed;
    const needsRequiredAction = needsShizuku || needsNrfr;
    const hasOptionalUpdate = appsStatus.nrfr.installed && appsStatus.nrfr.needUpdate;
    const isComplete = appsStatus.shizuku && appsStatus.nrfr.installed && !appsStatus.nrfr.error && !appsStatus.shizukuError;

    if (isComplete && !hasOptionalUpdate) {
        return (
            <div>
                <h2 className="text-lg font-semibold text-gray-800 mb-1">应用安装</h2>
                <p className="text-sm text-gray-500 mb-4">安装或更新所需的 Android 应用</p>

                <div className="p-4 bg-green-50 backdrop-blur-sm rounded-lg border border-green-200/70">
                    <h3 className="font-medium text-green-800 mb-1">所有必需应用已安装完成</h3>
                    <p className="text-sm text-green-600">可以继续下一步</p>
                    {appsStatus.nrfr.version && (
                        <p className="text-xs text-green-700 mt-1">Nrfr 版本：{appsStatus.nrfr.version}</p>
                    )}
                </div>

                <button
                    type="button"
                    onClick={onNext}
                    className="w-full mt-6 py-2.5 px-4 bg-blue-500 hover:bg-blue-600 text-white font-medium rounded-lg transition-colors"
                >
                    继续下一步
                </button>
            </div>
        );
    }

    return (
        <div>
            <h2 className="text-lg font-semibold text-gray-800 mb-1">应用安装</h2>
            <p className="text-sm text-gray-500 mb-4">安装或更新所需的 Android 应用</p>

            {needsShizuku && (
                <div className="p-4 mb-3 bg-white/50 backdrop-blur-sm rounded-lg border border-gray-200/70">
                    <h3 className="font-medium text-gray-800 mb-1">需要安装 Shizuku</h3>
                    <p className="text-sm text-gray-500">用于提供 ADB 权限支持，请在手机上授权</p>
                    {appsStatus.shizukuError && (
                        <p className="text-xs text-amber-700 mt-1 break-all">上次检测失败：{appsStatus.shizukuError}</p>
                    )}
                </div>
            )}

            {needsNrfr && (
                <div className="p-4 mb-3 bg-white/50 backdrop-blur-sm rounded-lg border border-gray-200/70">
                    <h3 className="font-medium text-gray-800 mb-1">需要安装 Nrfr</h3>
                    <p className="text-sm text-gray-500">用于修改 SIM 卡国家码</p>
                    {appsStatus.nrfr.error && (
                        <p className="text-xs text-amber-700 mt-1 break-all">上次检测失败：{appsStatus.nrfr.error}</p>
                    )}
                </div>
            )}

            {hasOptionalUpdate && !needsRequiredAction && (
                <div className="p-4 mb-3 bg-blue-50 backdrop-blur-sm rounded-lg border border-blue-200/70">
                    <h3 className="font-medium text-blue-800 mb-1">发现 Nrfr 新版本可用</h3>
                    <p className="text-sm text-blue-600">
                        当前版本 {appsStatus.nrfr.version || '未知'}，建议更新到最新版本
                    </p>
                    {appsStatus.nrfr.updateError && (
                        <p className="text-xs text-amber-700 mt-1 break-all">检查更新失败：{appsStatus.nrfr.updateError}</p>
                    )}
                </div>
            )}

            {needsRequiredAction && (
                <button
                    type="button"
                    onClick={() => void onInstall()}
                    disabled={isLoading}
                    className="w-full py-2.5 px-4 bg-blue-500 hover:bg-blue-600 text-white font-medium rounded-lg transition-colors disabled:bg-gray-300 mb-3"
                >
                    {isLoading ? '安装中...' : '安装必需应用'}
                </button>
            )}

            {hasOptionalUpdate && (
                <button
                    type="button"
                    onClick={() => void onUpdate()}
                    disabled={isLoading}
                    className="w-full py-2.5 px-4 bg-blue-500 hover:bg-blue-600 text-white font-medium rounded-lg transition-colors disabled:bg-gray-300 mb-3"
                >
                    {isLoading ? '更新中...' : '更新到最新版本'}
                </button>
            )}

            {!needsRequiredAction && (
                <button
                    type="button"
                    onClick={onNext}
                    disabled={isLoading}
                    className="w-full py-2.5 px-4 bg-blue-500 hover:bg-blue-600 text-white font-medium rounded-lg transition-colors disabled:bg-gray-300"
                >
                    {hasOptionalUpdate ? '继续下一步 (暂不更新)' : '继续下一步'}
                </button>
            )}
        </div>
    );
}

export default AppInstall;
