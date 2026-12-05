import React, {useCallback, useEffect, useRef, useState} from 'react';
import type {DeviceInfo} from '../../types';
import {ConnectWirelessADB, PairWirelessADB} from '../../../wailsjs/go/main/App';

interface Props {
    devices: DeviceInfo[];
    onSelect: (device: DeviceInfo) => void;
    onRefresh: () => void;
    isLoading?: boolean;
}

export const DeviceSelection: React.FC<Props> = ({devices, onSelect, onRefresh, isLoading = false}) => {
    const [isOpen, setIsOpen] = useState(false);
    const [searchTerm, setSearchTerm] = useState('');
    const [selectedDevice, setSelectedDevice] = useState<DeviceInfo | null>(null);
    const [isConfirmed, setIsConfirmed] = useState(false);
    const [lastDevices, setLastDevices] = useState<DeviceInfo[]>([]);
    const [showLoading, setShowLoading] = useState(false);
    const [showWireless, setShowWireless] = useState(false);
    const [wirelessAddr, setWirelessAddr] = useState('');
    const [pairCode, setPairCode] = useState('');
    const [wirelessMsg, setWirelessMsg] = useState('');
    const [wirelessBusy, setWirelessBusy] = useState(false);
    const loadingTimer = useRef<ReturnType<typeof setTimeout>>(null);

    // 处理加载状态的延迟显示
    useEffect(() => {
        if (isLoading) {
            // 延迟显示加载状态，避免闪烁
            loadingTimer.current = setTimeout(() => {
                setShowLoading(true);
            }, 300);
        } else {
            if (loadingTimer.current) {
                clearTimeout(loadingTimer.current);
            }
            setShowLoading(false);
        }
        return () => {
            if (loadingTimer.current) {
                clearTimeout(loadingTimer.current);
            }
        };
    }, [isLoading]);

    // 使用防抖处理设备列表更新
    useEffect(() => {
        const devicesStr = JSON.stringify(devices);
        const lastDevicesStr = JSON.stringify(lastDevices);

        if (devicesStr !== lastDevicesStr) {
            setLastDevices(devices);

            // 只在设备列表发生实质性变化时更新选中状态
            if (devices.length > 0 && !selectedDevice) {
                handleSelect(devices[0]);
            } else if (selectedDevice) {
                const deviceStillExists = devices.find(d => d.serial === selectedDevice.serial);
                if (!deviceStillExists) {
                    setSelectedDevice(null);
                    setIsConfirmed(false);
                }
            }
        }
    }, [devices, lastDevices, selectedDevice]);

    const filteredDevices = devices.filter(device =>
        device.model?.toLowerCase().includes(searchTerm.toLowerCase()) ||
        device.product?.toLowerCase().includes(searchTerm.toLowerCase()) ||
        device.serial.toLowerCase().includes(searchTerm.toLowerCase())
    );

    const handleSelect = useCallback((device: DeviceInfo) => {
        setSelectedDevice(device);
        setIsOpen(false);
        setIsConfirmed(false);
    }, []);

    const handleConfirm = useCallback(() => {
        if (selectedDevice) {
            setIsConfirmed(true);
            onSelect(selectedDevice);
        }
    }, [selectedDevice, onSelect]);

    // 自动刷新定时器
    useEffect(() => {
        const timer = setInterval(onRefresh, 2000);
        return () => clearInterval(timer);
    }, [onRefresh]);

    // 处理点击外部关闭下拉框
    useEffect(() => {
        const handleClickOutside = (event: MouseEvent) => {
            const target = event.target as HTMLElement;
            if (!target.closest('.device-dropdown')) {
                setIsOpen(false);
            }
        };

        document.addEventListener('mousedown', handleClickOutside);
        return () => document.removeEventListener('mousedown', handleClickOutside);
    }, []);

    const renderDeviceInfo = () => {
        if (selectedDevice) {
            return (
                <div className="min-h-[2.5rem] flex flex-col justify-center">
                    <div className="font-medium leading-snug">{selectedDevice.model || '未知设备'}</div>
                    <div className="text-sm text-gray-600 leading-snug">
                        {selectedDevice.product ? `${selectedDevice.product} • ` : ''}{selectedDevice.serial}
                    </div>
                </div>
            );
        }

        return (
            <div className="min-h-[2.5rem] flex items-center">
                <span className="text-gray-500">
                    {showLoading ? '正在检测设备...' : '请选择设备'}
                </span>
            </div>
        );
    };

    return (
        <div className="space-y-4">
            <h2 className="text-xl font-semibold text-center">选择设备</h2>

            <div className="relative device-dropdown">
                {/* 选择框 */}
                <button
                    type="button"
                    className={`w-full p-4 bg-white/50 backdrop-blur-sm rounded-lg transition-all text-left flex justify-between items-center ${
                        !isConfirmed && 'hover:bg-white/60'
                    }`}
                    onClick={() => !isConfirmed && setIsOpen(!isOpen)}
                    disabled={isConfirmed}
                >
                    {renderDeviceInfo()}
                    <div className="flex items-center ml-2 shrink-0">
                        {showLoading && (
                            <div className="animate-spin mr-2">
                                <svg className="w-4 h-4 text-gray-500" xmlns="http://www.w3.org/2000/svg" fill="none"
                                     viewBox="0 0 24 24">
                                    <circle className="opacity-25" cx="12" cy="12" r="10" stroke="currentColor"
                                            strokeWidth="4"></circle>
                                    <path className="opacity-75" fill="currentColor"
                                          d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z"></path>
                                </svg>
                            </div>
                        )}
                        {!isConfirmed && (
                            <svg
                                className={`w-5 h-5 transition-transform ${isOpen ? 'rotate-180' : ''}`}
                                fill="none"
                                stroke="currentColor"
                                viewBox="0 0 24 24"
                            >
                                <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M19 9l-7 7-7-7"/>
                            </svg>
                        )}
                        {isConfirmed && (
                            <svg className="w-5 h-5 text-green-500" fill="none" stroke="currentColor"
                                 viewBox="0 0 24 24">
                                <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M5 13l4 4L19 7"/>
                            </svg>
                        )}
                    </div>
                </button>

                {/* 下拉面板 */}
                {isOpen && !isConfirmed && (
                    <div
                        className="absolute z-10 w-full mt-1 bg-white/95 backdrop-blur-md rounded-lg shadow-lg overflow-hidden flex flex-col"
                        style={{
                            maxHeight: 'min(400px, calc(100vh - 300px))',
                            bottom: filteredDevices.length > 5 ? 'auto' : undefined
                        }}
                    >
                        {/* 搜索框 */}
                        <div className="sticky top-0 p-2 border-b border-gray-200 bg-white/95 backdrop-blur-md z-10">
                            <input
                                type="text"
                                className="w-full p-2 bg-white/50 rounded-md border border-gray-200 focus:outline-none focus:ring-2 focus:ring-blue-500"
                                placeholder="搜索设备..."
                                value={searchTerm}
                                onChange={(e) => setSearchTerm(e.target.value)}
                            />
                        </div>

                        {/* 设备列表 */}
                        <div className="overflow-y-auto overscroll-contain">
                            {filteredDevices.length > 0 ? (
                                filteredDevices.map((device) => (
                                    <button
                                        key={device.serial}
                                        className={`w-full p-4 text-left hover:bg-blue-50 transition-colors border-b border-gray-100 last:border-0 ${
                                            selectedDevice?.serial === device.serial ? 'bg-blue-50' : ''
                                        }`}
                                        onClick={() => handleSelect(device)}
                                    >
                                        <div className="min-h-[2.5rem] flex flex-col justify-center">
                                            <div className="font-medium leading-snug">{device.model || '未知设备'}</div>
                                            <div className="text-sm text-gray-600 leading-snug">
                                                {device.product ? `${device.product} • ` : ''}{device.serial}
                                            </div>
                                        </div>
                                    </button>
                                ))
                            ) : (
                                <div
                                    className="p-4 text-center text-gray-500 min-h-[4rem] flex items-center justify-center">
                                    {devices.length === 0 ? (
                                        <>
                                            {showLoading ? '正在检测设备...' : '未检测到设备'}
                                            {!showLoading && (
                                                <button
                                                    className="ml-2 text-blue-500 hover:text-blue-600"
                                                    onClick={() => {
                                                        setIsOpen(false);
                                                        onRefresh();
                                                    }}
                                                >
                                                    刷新
                                                </button>
                                            )}
                                        </>
                                    ) : (
                                        '没有找到匹配的设备'
                                    )}
                                </div>
                            )}
                        </div>
                    </div>
                )}
            </div>

            {/* 确认按钮 */}
            {selectedDevice && !isConfirmed && (
                <button
                    className="w-full bg-blue-500 hover:bg-blue-600 text-white font-medium py-2 px-4 rounded-lg transition-all"
                    onClick={handleConfirm}
                    disabled={showLoading}
                >
                    确认选择
                </button>
            )}

            {/* 刷新按钮 */}
            <div className="flex items-center justify-between gap-2 mt-2">
                <button
                    className="flex-1 p-2 text-blue-500 hover:text-blue-600 text-sm flex items-center justify-center"
                    onClick={() => {
                        setIsOpen(false);
                        onRefresh();
                    }}
                    disabled={showLoading || isConfirmed}
                >
                    {showLoading ? '正在检测设备...' : '刷新设备列表'}
                </button>
                <button
                    type="button"
                    className="p-2 text-gray-600 hover:text-blue-600 text-sm"
                    onClick={() => setShowWireless(v => !v)}
                    disabled={isConfirmed}
                >
                    {showWireless ? '收起无线 ADB' : '无线 ADB 连接'}
                </button>
            </div>

            {showWireless && !isConfirmed && (
                <div className="p-3 bg-white/50 rounded-lg space-y-2 text-sm">
                    <input
                        type="text"
                        className="w-full p-2 bg-white/80 rounded border border-gray-200 focus:outline-none focus:ring-2 focus:ring-blue-500"
                        placeholder="IP:端口（如 192.168.1.5:5555）"
                        value={wirelessAddr}
                        onChange={(e) => setWirelessAddr(e.target.value)}
                    />
                    <input
                        type="text"
                        className="w-full p-2 bg-white/80 rounded border border-gray-200 focus:outline-none focus:ring-2 focus:ring-blue-500"
                        placeholder="6 位配对码（仅首次配对需要）"
                        value={pairCode}
                        onChange={(e) => setPairCode(e.target.value)}
                    />
                    <div className="flex gap-2">
                        <button
                            type="button"
                            className="flex-1 py-1.5 px-3 bg-indigo-500 hover:bg-indigo-600 text-white rounded disabled:opacity-50"
                            disabled={wirelessBusy || !wirelessAddr || !pairCode}
                            onClick={async () => {
                                setWirelessBusy(true);
                                setWirelessMsg('');
                                try {
                                    const res = await PairWirelessADB(wirelessAddr, pairCode);
                                    setWirelessMsg(res || '配对成功');
                                } catch (e: any) {
                                    setWirelessMsg(e?.message || String(e));
                                } finally {
                                    setWirelessBusy(false);
                                }
                            }}
                        >
                            配对
                        </button>
                        <button
                            type="button"
                            className="flex-1 py-1.5 px-3 bg-blue-500 hover:bg-blue-600 text-white rounded disabled:opacity-50"
                            disabled={wirelessBusy || !wirelessAddr}
                            onClick={async () => {
                                setWirelessBusy(true);
                                setWirelessMsg('');
                                try {
                                    const res = await ConnectWirelessADB(wirelessAddr);
                                    setWirelessMsg(res || '连接成功');
                                    onRefresh();
                                } catch (e: any) {
                                    setWirelessMsg(e?.message || String(e));
                                } finally {
                                    setWirelessBusy(false);
                                }
                            }}
                        >
                            连接
                        </button>
                    </div>
                    {wirelessMsg && (
                        <div className="text-xs text-gray-700 break-all">{wirelessMsg}</div>
                    )}
                </div>
            )}
        </div>
    );
};
