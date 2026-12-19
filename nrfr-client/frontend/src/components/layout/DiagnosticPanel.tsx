import { useCallback, useEffect, useState, type CSSProperties } from "react";
import {
    CheckEnvironment,
    CopyDiagnosticLog,
    ExportDiagnosticLog,
    GetDiagnosticLog,
} from "../../../wailsjs/go/main/App";
import type {EnvironmentCheck, LogEntry} from "../../types";
import {errorMessage} from "../../utils/deviceState";

interface DiagnosticPanelProps {
    open: boolean;
    onClose: () => void;
}

function levelClass(level: string): string {
    switch ((level || '').toLowerCase()) {
        case 'error':
            return 'text-red-600';
        case 'warn':
            return 'text-amber-600';
        default:
            return 'text-gray-700';
    }
}

function CheckRow({label, ok, text}: {label: string; ok: boolean; text: string}) {
    return (
        <div className="flex items-start justify-between gap-3 py-1.5 border-b border-gray-100 last:border-b-0">
            <div className="min-w-0">
                <p className="text-sm font-medium text-gray-800">{label}</p>
                <p className="text-xs text-gray-500 break-all">{text || '-'}</p>
            </div>
            <span className={`shrink-0 inline-flex items-center px-2 py-0.5 rounded-full text-xs font-medium ${ok ? 'bg-green-100 text-green-700' : 'bg-red-100 text-red-700'}`}>
                {ok ? '正常' : '异常'}
            </span>
        </div>
    );
}

function DiagnosticPanel({open, onClose}: DiagnosticPanelProps) {
    const [env, setEnv] = useState<EnvironmentCheck | null>(null);
    const [envError, setEnvError] = useState('');
    const [envBusy, setEnvBusy] = useState(false);
    const [logs, setLogs] = useState<LogEntry[]>([]);
    const [logError, setLogError] = useState('');
    const [logBusy, setLogBusy] = useState(false);
    const [notice, setNotice] = useState('');
    const [noticeErr, setNoticeErr] = useState(false);

    const loadEnv = useCallback(async () => {
        setEnvBusy(true);
        setEnvError('');
        try {
            const res = await CheckEnvironment();
            setEnv(res);
        } catch (err) {
            setEnv(null);
            setEnvError(errorMessage(err) || '自检失败');
        } finally {
            setEnvBusy(false);
        }
    }, []);

    const loadLogs = useCallback(async () => {
        setLogBusy(true);
        setLogError('');
        try {
            const res = await GetDiagnosticLog();
            setLogs(res || []);
        } catch (err) {
            setLogs([]);
            setLogError(errorMessage(err) || '读取日志失败');
        } finally {
            setLogBusy(false);
        }
    }, []);

    useEffect(() => {
        if (!open) {
            return;
        }
        setNotice('');
        setNoticeErr(false);
        void loadEnv();
        void loadLogs();
    }, [open, loadEnv, loadLogs]);

    if (!open) {
        return null;
    }

    const handleCopy = async () => {
        setNotice('');
        setNoticeErr(false);
        try {
            await CopyDiagnosticLog();
            setNotice('诊断日志已复制到剪贴板');
        } catch (err) {
            setNoticeErr(true);
            setNotice(`复制失败：${errorMessage(err)}`);
        }
    };

    const handleExport = async () => {
        setNotice('');
        setNoticeErr(false);
        try {
            const path = await ExportDiagnosticLog();
            if (path) {
                setNotice(`诊断日志已导出到：${path}`);
            } else {
                setNotice('已取消导出');
            }
        } catch (err) {
            setNoticeErr(true);
            setNotice(`导出失败：${errorMessage(err)}`);
        }
    };

    return (
        <div
            className="fixed inset-0 z-50 flex items-start justify-center bg-black/30 p-4 overflow-y-auto"
            role="dialog"
            aria-modal="true"
            aria-label="诊断与日志"
            onClick={(e) => {
                if (e.target === e.currentTarget) {
                    onClose();
                }
            }}
        >
            <div className="w-full max-w-2xl bg-white rounded-xl shadow-xl my-8" style={{'--wails-draggable': 'no-drag'} as CSSProperties}>
                <div className="flex items-center justify-between px-5 py-3 border-b border-gray-200">
                    <h2 className="text-base font-semibold text-gray-800">诊断与日志</h2>
                    <div className="flex items-center gap-2">
                        <button
                            type="button"
                            onClick={() => void loadEnv()}
                            disabled={envBusy}
                            className="px-3 py-1 text-xs font-medium text-blue-600 hover:text-blue-800 border border-blue-200 rounded disabled:text-gray-400"
                        >
                            {envBusy ? '自检中...' : '重新自检'}
                        </button>
                        <button
                            type="button"
                            onClick={onClose}
                            aria-label="关闭诊断面板"
                            className="px-2.5 py-1 text-sm text-gray-500 hover:text-gray-800 rounded hover:bg-gray-100"
                        >
                            关闭
                        </button>
                    </div>
                </div>

                <div className="p-5 space-y-5 max-h-[70vh] overflow-y-auto">
                    {notice && (
                        <div className={`rounded-lg px-3 py-2 text-sm break-all ${noticeErr ? 'bg-red-50 text-red-700' : 'bg-green-50 text-green-700'}`} role={noticeErr ? 'alert' : 'status'}>
                            {notice}
                        </div>
                    )}

                    <section>
                        <h3 className="text-sm font-semibold text-gray-700 mb-2">客户端自检</h3>
                        {envError && (
                            <div className="rounded-lg bg-red-50 px-3 py-2 text-sm text-red-700 break-all mb-2" role="alert">
                                自检失败：{envError}
                            </div>
                        )}
                        {env && (
                            <div className="rounded-lg border border-gray-200 px-3 py-1">
                                <CheckRow
                                    label="客户端版本"
                                    ok={true}
                                    text={`${env.clientVersion}（${env.os}/${env.arch}）`}
                                />
                                <CheckRow
                                    label="ADB 可执行文件"
                                    ok={env.adbAvailable}
                                    text={`${env.adbPath || '-'}${env.adbVersion ? ` · ${env.adbVersion}` : ''}${env.adbError ? ` · ${env.adbError}` : ''}`}
                                />
                                <CheckRow
                                    label="ADB 服务地址"
                                    ok={Boolean(env.adbServerAddress) && !env.adbError}
                                    text={`${env.adbServerAddress || '-'}${env.adbServerVersion ? ` · 服务版本 ${env.adbServerVersion}` : ''}`}
                                />
                                <CheckRow
                                    label="内置资源 APK"
                                    ok={env.resources.length > 0 && env.resources.every((r) => r.exists)}
                                    text={env.resources.length > 0
                                        ? env.resources.map((r) => `${r.name}: ${r.exists ? '存在' : '缺失'}${r.path ? `（${r.path}）` : ''}`).join('；')
                                        : `未找到内置资源（资源目录：${env.resourcesDir || '-'}）`}
                                />
                                <CheckRow
                                    label="当前设备"
                                    ok={env.deviceConnected}
                                    text={env.deviceSelected
                                        ? `${env.deviceSerial} · 状态 ${env.deviceState || '未知'}`
                                        : '尚未选择设备'}
                                />
                                <CheckRow
                                    label="Shizuku"
                                    ok={env.shizukuInstalled && env.shizukuRunning}
                                    text={env.shizukuError
                                        ? `检测失败：${env.shizukuError}`
                                        : `已安装：${env.shizukuInstalled ? '是' : '否'} · 运行中：${env.shizukuRunning ? '是' : '否'}`}
                                />
                                <CheckRow
                                    label="Nrfr"
                                    ok={env.nrfrInstalled}
                                    text={env.nrfrError
                                        ? `检测失败：${env.nrfrError}`
                                        : `已安装：${env.nrfrInstalled ? '是' : '否'}${env.nrfrVersion ? ` · 版本 ${env.nrfrVersion}` : ''}`}
                                />
                                <CheckRow
                                    label="配置目录"
                                    ok={Boolean(env.configDir)}
                                    text={env.configDir || '-'}
                                />
                                <p className="text-[11px] text-gray-400 py-1">自检时间：{env.generatedAt}</p>
                            </div>
                        )}
                    </section>

                    <section>
                        <div className="flex items-center justify-between mb-2">
                            <h3 className="text-sm font-semibold text-gray-700">诊断日志（自动脱敏）</h3>
                            <div className="flex items-center gap-2">
                                <button
                                    type="button"
                                    onClick={() => void loadLogs()}
                                    disabled={logBusy}
                                    className="px-2.5 py-1 text-xs font-medium text-gray-600 hover:text-gray-900 border border-gray-200 rounded disabled:text-gray-400"
                                >
                                    {logBusy ? '刷新中...' : '刷新'}
                                </button>
                                <button
                                    type="button"
                                    onClick={() => void handleCopy()}
                                    className="px-2.5 py-1 text-xs font-medium text-blue-600 hover:text-blue-800 border border-blue-200 rounded"
                                >
                                    复制日志
                                </button>
                                <button
                                    type="button"
                                    onClick={() => void handleExport()}
                                    className="px-2.5 py-1 text-xs font-medium text-white bg-blue-500 hover:bg-blue-600 rounded"
                                >
                                    导出日志
                                </button>
                            </div>
                        </div>
                        {logError && (
                            <div className="rounded-lg bg-red-50 px-3 py-2 text-sm text-red-700 break-all mb-2" role="alert">
                                读取日志失败：{logError}
                            </div>
                        )}
                        {logs.length === 0 && !logError
                            ? <p className="text-sm text-gray-500">暂无日志</p>
                            : (
                                <div className="rounded-lg bg-gray-50 border border-gray-200 p-3 max-h-64 overflow-y-auto font-mono text-xs leading-5">
                                    {logs.map((entry, index) => (
                                        <div key={`${entry.time}-${index}`} className={levelClass(entry.level)}>
                                            <span className="text-gray-400">[{entry.time}]</span>{' '}
                                            <span className="uppercase">{(entry.level || 'info').padEnd(5, ' ')}</span>{' '}
                                            <span className="break-all whitespace-pre-wrap">{entry.message}</span>
                                        </div>
                                    ))}
                                </div>
                            )}
                    </section>
                </div>
            </div>
        </div>
    );
}

export default DiagnosticPanel;
