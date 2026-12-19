import React, {useEffect, useState} from 'react';
import logo from '../../assets/images/logo.png';
import {GetClientVersion, WindowClose, WindowMaximise, WindowMinimise} from '../../../wailsjs/go/main/App';
import {BrowserOpenURL} from '../../../wailsjs/runtime/runtime';
import DiagnosticPanel from './DiagnosticPanel';

export const TitleBar: React.FC = () => {
    const [showAbout, setShowAbout] = useState(false);
    const [showDiagnostic, setShowDiagnostic] = useState(false);
    const [clientVersion, setClientVersion] = useState('');

    useEffect(() => {
        let cancelled = false;
        GetClientVersion()
            .then((version) => {
                if (!cancelled) {
                    setClientVersion(version || '1.3.0');
                }
            })
            .catch(() => {
                if (!cancelled) {
                    setClientVersion((v) => v || '1.3.0');
                }
            });
        return () => {
            cancelled = true;
        };
    }, []);

    const handleFollow = () => {
        BrowserOpenURL('https://x.com/intent/follow?screen_name=actkites');
    };

    return (
        <div className="relative">
            <div className="bg-white/30 backdrop-blur-md h-8 flex items-center px-4"
                 style={{"--wails-draggable": "drag"} as React.CSSProperties}>
                <div className="flex-1 flex items-center space-x-2">
                    <img src={logo} className="w-4 h-4" alt="logo"/>
                    <div className="text-sm font-semibold text-gray-700">Nrfr - 快速启动工具</div>
                    <span className="text-xs text-gray-500">v{clientVersion || '1.3.0'}</span>
                </div>
                <div className="flex space-x-2 items-center" style={{"--wails-draggable": "no-drag"} as React.CSSProperties}>
                    <button
                        className="text-gray-600 hover:text-gray-800 px-1.5 text-xs"
                        onClick={() => {
                            setShowDiagnostic(true);
                            setShowAbout(false);
                        }}
                        title="诊断与日志"
                        aria-label="打开诊断与日志"
                    >
                        诊断
                    </button>
                    <button
                        className="text-gray-600 hover:text-gray-800 px-2"
                        onClick={() => setShowAbout(!showAbout)}
                        title="关于"
                        aria-label="打开关于页面"
                    >
                        <svg xmlns="http://www.w3.org/2000/svg" className="h-4 w-4" viewBox="0 0 20 20"
                             fill="currentColor">
                            <path fillRule="evenodd"
                                  d="M18 10a8 8 0 11-16 0 8 8 0 0116 0zm-7-4a1 1 0 11-2 0 1 1 0 012 0zM9 9a1 1 0 000 2v3a1 1 0 001 1h1a1 1 0 100-2v-3a1 1 0 00-1-1H9z"
                                  clipRule="evenodd"/>
                        </svg>
                    </button>
                    <button className="window-control-button bg-yellow-400 hover:bg-yellow-500" title="最小化"
                            aria-label="最小化窗口" onClick={() => WindowMinimise()}></button>
                    <button className="window-control-button bg-green-400 hover:bg-green-500" title="最大化"
                            aria-label="最大化窗口" onClick={() => WindowMaximise()}></button>
                    <button className="window-control-button bg-red-400 hover:bg-red-500" title="关闭"
                            aria-label="关闭窗口" onClick={() => WindowClose()}></button>
                </div>
            </div>

            {showAbout && (
                <div
                    className="fixed right-2 top-10 w-72 bg-white/95 backdrop-blur-md rounded-xl shadow-2xl border border-gray-100 p-4 z-40"
                    style={{"--wails-draggable": "no-drag"} as React.CSSProperties}>
                    <div className="space-y-3">
                        <button
                            onClick={() => setShowAbout(false)}
                            className="absolute right-2 top-2 text-gray-400 hover:text-gray-600 transition-colors"
                            title="关闭"
                            aria-label="关闭关于页面"
                        >
                            <svg xmlns="http://www.w3.org/2000/svg" className="h-4 w-4" fill="none" viewBox="0 0 24 24"
                                 stroke="currentColor">
                                <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={1.5}
                                      d="M6 18L18 6M6 6l12 12"/>
                            </svg>
                        </button>

                        <div className="pr-6">
                            <p className="text-sm font-semibold text-gray-800">Nrfr 快速启动工具</p>
                            <p className="text-xs text-gray-500 mt-1">客户端版本：v{clientVersion || '1.3.0'}</p>
                        </div>

                        <div className="flex items-center space-x-3 bg-blue-50/50 rounded-lg p-3">
                            <span className="text-gray-600">关注作者：</span>
                            <button
                                onClick={handleFollow}
                                className="flex items-center space-x-1.5 text-blue-500 hover:text-blue-600 transition-colors"
                            >
                                <svg xmlns="http://www.w3.org/2000/svg" className="h-5 w-5" viewBox="0 0 24 24"
                                     fill="currentColor">
                                    <path
                                        d="M18.244 2.25h3.308l-7.227 8.26 8.502 11.24H16.17l-5.214-6.817L4.99 21.75H1.68l7.73-8.835L1.254 2.25H8.08l4.713 6.231zm-1.161 17.52h1.833L7.084 4.126H5.117z"/>
                                </svg>
                                <span className="font-medium">@actkites</span>
                            </button>
                        </div>
                    </div>
                </div>
            )}

            <DiagnosticPanel open={showDiagnostic} onClose={() => setShowDiagnostic(false)}/>
        </div>
    );
};
