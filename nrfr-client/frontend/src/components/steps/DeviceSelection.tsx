import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
    ConnectWirelessADB,
    ForgetWirelessEndpoint,
    GetWirelessHistory,
    PairWirelessADB,
} from "../../../wailsjs/go/main/App";
import type {DeviceInfo, WirelessEndpoint} from "../../types";
import {errorMessage, getDeviceStateMeta} from "../../utils/deviceState";

interface DeviceSelectionProps {
    devices: DeviceInfo[];
    onSelect: (device: DeviceInfo) => Promise<boolean>;
    onRefresh: () => void;
    isLoading?: boolean;
    /** 当前是否停留在设备选择步骤；为 false 或组件卸载时暂停 2s 轮询 */
    active?: boolean;
}

function DeviceSelection({devices, onSelect, onRefresh, isLoading = false, active = true}: DeviceSelectionProps) {
    const [isOpen, setIsOpen] = useState(false);
    const [searchTerm, setSearchTerm] = useState('');
    const [selectedDevice, setSelectedDevice] = useState<DeviceInfo | null>(null);
    const [isConfirmed, setIsConfirmed] = useState(false);
    const [actionError, setActionError] = useState('');
    const [lastDevices, setLastDevices] = useState<DeviceInfo[]>([]);
    const [showLoading, setShowLoading] = useState(false);
    const loadingTimerRef = useRef<number | null>(null);

    const [showWireless, setShowWireless] = useState(false);
    const [wirelessAddr, setWirelessAddr] = useState('');
    const [pairAddress, setPairAddress] = useState('');
    const [pairCode, setPairCode] = useState('');
    const [wirelessMsg, setWirelessMsg] = useState('');
    const [wirelessErr, setWirelessErr] = useState('');
    const [wirelessBusy, setWirelessBusy] = useState<'pair' | 'connect' | ''>('');
    const [history, setHistory] = useState<WirelessEndpoint[]>([]);
    const [reconnecting, setReconnecting] = useState('');

    // 延迟显示 loading，避免轮询刷新时闪烁
    useEffect(() => {
        if (isLoading) {
            loadingTimerRef.current = window.setTimeout(() => setShowLoading(true), 300);
        } else {
            if (loadingTimerRef.current) {
                clearTimeout(loadingTimerRef.current);
                loadingTimerRef.current = null;
            }
            setShowLoading(false);
        }
        return () => {
            if (loadingTimerRef.current) {
                clearTimeout(loadingTimerRef.current);
                loadingTimerRef.current = null;
            }
        };
    }, [isLoading]);

    // 仅在当前步骤且页面可见时每 2 秒刷新设备列表；离开步骤或卸载时停止。
    useEffect(() => {
        if (!active) {
            return;
        }
        const tick = () => {
            if (document.visibilityState === 'hidden') {
                return;
            }
            onRefresh();
        };
        const timer = window.setInterval(tick, 2000);
        const onVisibility = () => {
            if (document.visibilityState === 'visible') {
                onRefresh();
            }
        };
        document.addEventListener('visibilitychange', onVisibility);
        return () => {
            window.clearInterval(timer);
            document.removeEventListener('visibilitychange', onVisibility);
        };
    }, [active, onRefresh]);

    // 设备列表变化时同步当前选择
    useEffect(() => {
        if (devices.length > 0) {
            setLastDevices((prev) => (
                prev.length === devices.length &&
                prev.every((d, i) => d.serial === devices[i].serial && d.state === devices[i].state)
                    ? prev
                    : devices
            ));
        }
        if (devices.length === 0) {
            if (selectedDevice) {
                setSelectedDevice(null);
                setIsConfirmed(false);
            }
            return;
        }
        if (selectedDevice) {
            const fresh = devices.find((d) => d.serial === selectedDevice.serial);
            if (!fresh) {
                setSelectedDevice(null);
                setIsConfirmed(false);
            } else if (fresh.state !== selectedDevice.state || fresh.model !== selectedDevice.model) {
                setSelectedDevice(fresh);
                if (fresh.state !== 'device') {
                    setIsConfirmed(false);
                }
            }
            return;
        }
        const firstReady = devices.find((d) => d.state === 'device');
        if (firstReady) {
            setSelectedDevice(firstReady);
        }
    }, [devices, selectedDevice]);

    const loadHistory = useCallback(async () => {
        try {
            const list = await GetWirelessHistory();
            const items = list || [];
            setHistory(items);
            if (items.length > 0) {
                setWirelessAddr((prev) => (prev.trim() ? prev : items[0].address));
            }
        } catch (err) {
            setWirelessErr(`读取无线 ADB 历史失败：${errorMessage(err)}`);
        }
    }, []);

    useEffect(() => {
        void loadHistory();
    }, [loadHistory]);

    const filteredDevices = useMemo(() => {
        const kw = searchTerm.trim().toLowerCase();
        if (!kw) {
            return devices;
        }
        return devices.filter((device) =>
            (device.model || '').toLowerCase().includes(kw) ||
            (device.product || '').toLowerCase().includes(kw) ||
            (device.serial || '').toLowerCase().includes(kw));
    }, [devices, searchTerm]);

    const selectedMeta = getDeviceStateMeta(selectedDevice?.state);

    const handleChoose = (device: DeviceInfo) => {
        setSelectedDevice(device);
        setIsConfirmed(false);
        setActionError('');
        setIsOpen(false);
    };

    const handleConfirmSelect = async () => {
        if (!selectedDevice || isConfirmed || !selectedMeta.ok) {
            return;
        }
        setIsConfirmed(true);
        setActionError('');
        try {
            const ok = await onSelect(selectedDevice);
            if (ok === false) {
                // 选择失败时必须复位，避免按钮永久停在“已确认”
                setIsConfirmed(false);
            }
        } catch (err) {
            setIsConfirmed(false);
            setActionError(`选择设备失败：${errorMessage(err)}`);
        }
    };

    const handleWirelessMessage = (msg: string, isErr: boolean) => {
        if (isErr) {
            setWirelessErr(msg);
            setWirelessMsg('');
        } else {
            setWirelessMsg(msg);
            setWirelessErr('');
        }
    };

    const handlePair = async () => {
        setWirelessBusy('pair');
        setWirelessErr('');
        setWirelessMsg('');
        try {
            const out = await PairWirelessADB(pairAddress.trim() || wirelessAddr.trim(), pairCode.trim());
            handleWirelessMessage(out || '配对成功', false);
            // 配对成功后清空一次性配对码
            setPairCode('');
        } catch (err) {
            handleWirelessMessage(errorMessage(err), true);
        } finally {
            setWirelessBusy('');
        }
    };

    const doConnect = async (addr: string) => {
        const out = await ConnectWirelessADB(addr);
        handleWirelessMessage(out || '连接成功', false);
        await loadHistory();
        onRefresh();
    };

    const handleConnect = async () => {
        setWirelessBusy('connect');
        setWirelessErr('');
        setWirelessMsg('');
        try {
            await doConnect(wirelessAddr.trim());
        } catch (err) {
            handleWirelessMessage(errorMessage(err), true);
        } finally {
            setWirelessBusy('');
        }
    };

    const handleReconnect = async (addr: string) => {
        setReconnecting(addr);
        setWirelessAddr(addr);
        setWirelessErr('');
        setWirelessMsg('');
        try {
            await doConnect(addr);
        } catch (err) {
            handleWirelessMessage(errorMessage(err), true);
        } finally {
            setReconnecting('');
        }
    };

    const handleForget = async (addr: string) => {
        try {
            await ForgetWirelessEndpoint(addr);
            await loadHistory();
        } catch (err) {
            handleWirelessMessage(`删除历史失败：${errorMessage(err)}`, true);
        }
    };

    const deviceLabel = (device: DeviceInfo) => device.model || device.product || '未知设备';

    return (
        <div>
            <div className="mb-6">
                <h2 className="text-lg font-semibold text-gray-800 mb-1">选择设备</h2>
                <p className="text-sm text-gray-500">请选择要操作的 Android 设备（需要设备状态为“已连接”）</p>
            </div>

            <div className="relative">
                <div className="flex gap-2">
                    <div className="flex-1">
                        <button
                            type="button"
                            className="w-full px-4 py-3 text-left bg-white/50 backdrop-blur-sm border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500 flex justify-between items-center"
                            onClick={() => setIsOpen(!isOpen)}
                            aria-expanded={isOpen}
                            aria-haspopup="listbox"
                        >
                            <span className="truncate">
                                {selectedDevice
                                    ? `${deviceLabel(selectedDevice)} • ${selectedDevice.serial}`
                                    : showsDevices(devices) ? '请选择设备' : '未检测到设备'}
                            </span>
                            <svg className={`w-4 h-4 transition-transform ${isOpen ? 'rotate-180' : ''}`} fill="none" stroke="currentColor" viewBox="0 0 24 24">
                                <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M19 9l-7 7-7-7"/>
                            </svg>
                        </button>
                    </div>
                </div>

                {selectedDevice && (
                    <div className={`mt-2 flex items-start gap-2 text-sm rounded-lg px-3 py-2 ${selectedMeta.ok ? 'bg-green-50 text-green-700' : 'bg-amber-50 text-amber-800'}`}>
                        <span className={`inline-flex items-center px-2 py-0.5 rounded-full text-xs font-medium ${selectedMeta.ok ? 'bg-green-100 text-green-700' : 'bg-amber-100 text-amber-800'}`}>
                            {selectedMeta.label}
                        </span>
                        {!selectedMeta.ok && <span className="leading-6">{selectedMeta.hint}</span>}
                    </div>
                )}

                {isOpen && (
                    <div className="absolute z-10 w-full mt-1 bg-white/95 backdrop-blur-md border border-gray-200 rounded-lg shadow-lg overflow-hidden"
                         style={{maxHeight: 'min(400px, calc(100vh - 300px))'}}>
                        <div className="p-2 border-b border-gray-100">
                            <input
                                type="text"
                                placeholder="搜索设备型号或序列号..."
                                value={searchTerm}
                                onChange={(e) => setSearchTerm(e.target.value)}
                                className="w-full px-3 py-1.5 text-sm bg-gray-50 border border-gray-200 rounded focus:outline-none focus:ring-1 focus:ring-blue-500"
                                autoFocus
                            />
                        </div>
                        <div className="overflow-y-auto" style={{maxHeight: 'min(340px, calc(100vh - 360px))'}}>
                            {filteredDevices.length > 0 ? filteredDevices.map((device) => {
                                const meta = getDeviceStateMeta(device.state);
                                const isSelected = selectedDevice?.serial === device.serial;
                                return (
                                    <button
                                        key={device.serial}
                                        type="button"
                                        className={`w-full px-4 py-2.5 text-left hover:bg-blue-50 transition-colors flex items-center justify-between gap-2 ${isSelected ? 'bg-blue-50' : ''}`}
                                        onClick={() => handleChoose(device)}
                                    >
                                        <span className="min-w-0">
                                            <span className="block text-sm font-medium text-gray-800 truncate">{deviceLabel(device)}</span>
                                            <span className="block text-xs text-gray-500 truncate">{device.product} • {device.serial}</span>
                                        </span>
                                        <span className={`shrink-0 inline-flex items-center px-2 py-0.5 rounded-full text-xs font-medium ${meta.ok ? 'bg-green-100 text-green-700' : 'bg-amber-100 text-amber-800'}`}>
                                            {meta.label}
                                        </span>
                                    </button>
                                );
                            }) : (
                                <div className="px-4 py-6 text-center text-gray-500">
                                    <p>未找到匹配的设备</p>
                                </div>
                            )}
                            {devices.length === 0 && (
                                <div className="border-t border-gray-100 px-4 py-3 text-center">
                                    <p className="text-xs text-gray-500 mb-2">请通过 USB 或无线 ADB 连接设备，并确保已在手机上开启 USB 调试</p>
                                    <button
                                        type="button"
                                        onClick={onRefresh}
                                        disabled={isLoading}
                                        className="px-3 py-1 text-xs font-medium text-blue-600 hover:text-blue-800 disabled:text-gray-400"
                                    >
                                        {showLoading ? '刷新中...' : '立即刷新'}
                                    </button>
                                </div>
                            )}
                        </div>
                    </div>
                )}
            </div>

            <div className="mt-4">
                {selectedDevice && selectedDevice.state !== 'device' && (
                    <p className="mb-3 text-xs text-amber-700">{selectedMeta.hint}</p>
                )}
                {actionError && (
                    <div className="mb-3 rounded-lg bg-red-50 px-3 py-2 text-sm text-red-700" role="alert">
                        {actionError}
                    </div>
                )}
                {(!selectedDevice || !selectedMeta.ok) && devices.length > 0 && (!selectedDevice || selectedDevice.state === 'device') && (
                    <p className="mb-3 text-xs text-gray-500">当前没有状态为“已连接”的设备，请根据上方提示在手机上授权或重新连接。</p>
                )}
                {selectedDevice && selectedMeta.ok && (
                    <button
                        type="button"
                        onClick={handleConfirmSelect}
                        disabled={isConfirmed || isLoading}
                        className={`w-full py-2.5 px-4 rounded-lg font-medium transition-colors ${
                            isConfirmed
                                ? 'bg-green-500 text-white cursor-default'
                                : 'bg-blue-500 hover:bg-blue-600 text-white disabled:bg-gray-300'
                        }`}
                    >
                        {isConfirmed ? '已确认' : '确认选择'}
                    </button>
                )}
            </div>

            <div className="mt-4 flex gap-2">
                <button
                    type="button"
                    onClick={onRefresh}
                    disabled={isLoading}
                    className="flex-1 py-2 px-4 bg-white/50 hover:bg-white/80 border border-gray-200 rounded-lg text-sm font-medium text-gray-700 transition-colors disabled:opacity-60"
                >
                    {showLoading ? '刷新中...' : '刷新设备列表'}
                </button>
                <button
                    type="button"
                    onClick={() => setShowWireless(!showWireless)}
                    className="flex-1 py-2 px-4 bg-white/50 hover:bg-white/80 border border-gray-200 rounded-lg text-sm font-medium text-gray-700 transition-colors"
                >
                    {showWireless ? '收起无线 ADB' : '无线 ADB 连接'}
                </button>
            </div>

            {showWireless && (
                <div className="mt-4 p-4 bg-white/50 backdrop-blur-sm border border-gray-200 rounded-lg space-y-3">
                    <p className="text-xs text-gray-500 leading-5">
                        首次使用请在手机「开发者选项 → 无线调试」中打开开关：先用配对码配对，再填写屏幕上的 IP:端口连接。
                    </p>

                    <div>
                        <label className="block text-xs font-medium text-gray-600 mb-1" htmlFor="wireless-connect-address">连接地址（IP:端口）</label>
                        <input
                            id="wireless-connect-address"
                            type="text"
                            placeholder="IP:端口（如 192.168.1.5:5555）"
                            value={wirelessAddr}
                            onChange={(e) => setWirelessAddr(e.target.value)}
                            className="w-full px-3 py-2 text-sm bg-white border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500"
                        />
                    </div>

                    <div>
                        <label className="block text-xs font-medium text-gray-600 mb-1" htmlFor="wireless-pair-address">配对地址（手机「使用配对码配对设备」弹窗中的 IP:端口）</label>
                        <input
                            id="wireless-pair-address"
                            type="text"
                            placeholder="留空则使用上面的连接地址"
                            value={pairAddress}
                            onChange={(e) => setPairAddress(e.target.value)}
                            className="w-full px-3 py-2 text-sm bg-white border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500"
                        />
                    </div>

                    <div>
                        <label className="block text-xs font-medium text-gray-600 mb-1" htmlFor="wireless-pair-code">6 位配对码</label>
                        <input
                            id="wireless-pair-code"
                            type="text"
                            inputMode="numeric"
                            maxLength={6}
                            placeholder="6 位配对码（仅首次配对需要）"
                            value={pairCode}
                            onChange={(e) => setPairCode(e.target.value.replace(/\D/g, ''))}
                            className="w-full px-3 py-2 text-sm bg-white border border-gray-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-500"
                        />
                    </div>

                    <div className="flex gap-2">
                        <button
                            type="button"
                            onClick={handlePair}
                            disabled={wirelessBusy !== ''}
                            className="flex-1 py-2 px-3 bg-gray-800 hover:bg-gray-900 text-white text-sm font-medium rounded-lg transition-colors disabled:bg-gray-400"
                        >
                            {wirelessBusy === 'pair' ? '配对中...' : '配对'}
                        </button>
                        <button
                            type="button"
                            onClick={handleConnect}
                            disabled={wirelessBusy !== ''}
                            className="flex-1 py-2 px-3 bg-blue-500 hover:bg-blue-600 text-white text-sm font-medium rounded-lg transition-colors disabled:bg-gray-400"
                        >
                            {wirelessBusy === 'connect' ? '连接中...' : '连接'}
                        </button>
                    </div>

                    {wirelessErr && (
                        <p className="text-xs text-red-700 bg-red-50 rounded-lg px-3 py-2 break-all" role="alert">{wirelessErr}</p>
                    )}
                    {wirelessMsg && (
                        <p className="text-xs text-green-700 bg-green-50 rounded-lg px-3 py-2 break-all">{wirelessMsg}</p>
                    )}

                    {history.length > 0 && (
                        <div className="pt-1 border-t border-gray-200/70">
                            <p className="text-xs font-medium text-gray-600 mb-2">最近连接</p>
                            <ul className="space-y-1.5">
                                {history.map((item) => (
                                    <li key={item.address} className="flex items-center gap-2 bg-white/70 rounded-lg px-3 py-2">
                                        <div className="min-w-0 flex-1">
                                            <p className="text-xs font-mono text-gray-800 truncate">{item.address}</p>
                                            <p className="text-[11px] text-gray-400">上次连接：{formatTime(item.lastConnected)}</p>
                                        </div>
                                        <button
                                            type="button"
                                            onClick={() => handleReconnect(item.address)}
                                            disabled={wirelessBusy !== '' || reconnecting !== ''}
                                            className="shrink-0 px-2 py-1 text-xs font-medium text-blue-600 hover:text-blue-800 border border-blue-200 rounded disabled:text-gray-400 disabled:border-gray-200"
                                        >
                                            {reconnecting === item.address ? '重连中...' : '一键重连'}
                                        </button>
                                        <button
                                            type="button"
                                            onClick={() => handleForget(item.address)}
                                            disabled={wirelessBusy !== '' || reconnecting !== ''}
                                            aria-label={`删除 ${item.address} 的历史记录`}
                                            className="shrink-0 px-2 py-1 text-xs text-gray-400 hover:text-red-600"
                                        >
                                            删除
                                        </button>
                                    </li>
                                ))}
                            </ul>
                        </div>
                    )}
                </div>
            )}
        </div>
    );
}

function showsDevices(devices: DeviceInfo[]): boolean {
    return devices.length > 0;
}

function formatTime(value: string): string {
    if (!value) {
        return '-';
    }
    const date = new Date(value);
    if (Number.isNaN(date.getTime())) {
        return value;
    }
    return date.toLocaleString('zh-CN', {hour12: false});
}

export default DeviceSelection;
