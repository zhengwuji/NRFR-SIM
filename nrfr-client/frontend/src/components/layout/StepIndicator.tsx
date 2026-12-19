interface StepIndicatorProps {
    currentStep: number;
    /** 已到达过的最大步骤，供回退导航；缺省等于 currentStep */
    maxVisitedStep?: number;
    onStepClick?: (step: number) => void;
}

const STEPS = [1, 2, 3, 4, 5];

function StepIndicator({currentStep, maxVisitedStep, onStepClick}: StepIndicatorProps) {
    const highest = Math.max(currentStep, maxVisitedStep ?? currentStep);
    const canGoBack = typeof onStepClick === 'function';

    return (
        <div className="mb-8">
            <div className="flex justify-between items-center">
                {STEPS.map((step, index) => {
                    const isCurrent = step === currentStep;
                    const isCompleted = step < currentStep;
                    const isReachable = canGoBack && step !== currentStep && step <= highest;
                    const dotClass = isCompleted
                        ? 'bg-green-500 text-white'
                        : isCurrent
                            ? 'bg-blue-500 text-white'
                            : 'bg-gray-200 text-gray-500';
                    return (
                        <div key={step} className="flex items-center flex-1 last:flex-none">
                            <button
                                type="button"
                                onClick={() => {
                                    if (isReachable && onStepClick) {
                                        onStepClick(step);
                                    }
                                }}
                                disabled={!isReachable}
                                aria-label={`步骤 ${step}${isCurrent ? '（当前）' : isCompleted ? '（已完成，可返回）' : ''}`}
                                aria-current={isCurrent ? 'step' : undefined}
                                title={isReachable ? '点击返回此步骤' : undefined}
                                className={`w-8 h-8 rounded-full flex items-center justify-center text-sm font-medium transition-colors ${dotClass} ${
                                    isReachable ? 'cursor-pointer ring-2 ring-offset-1 ring-blue-300 hover:ring-blue-500' : 'cursor-default'
                                }`}
                            >
                                {isCompleted ? (
                                    <svg className="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                                        <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M5 13l4 4L19 7"/>
                                    </svg>
                                ) : step}
                            </button>
                            {index < STEPS.length - 1 && (
                                <div className={`flex-1 h-1 mx-2 rounded ${step < currentStep ? 'bg-green-500' : 'bg-gray-200'}`}/>
                            )}
                        </div>
                    );
                })}
            </div>
        </div>
    );
}

export default StepIndicator;
