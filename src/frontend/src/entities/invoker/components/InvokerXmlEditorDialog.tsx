import { useMemo, useState } from 'react'
import { Alert } from 'antd'
import AceEditor from 'react-ace'
import type { IMarker } from 'react-ace'
import 'ace-builds/src-noconflict/mode-xml'
import 'ace-builds/src-noconflict/theme-tomorrow'
import 'ace-builds/src-noconflict/theme-tomorrow_night'
import { Dialog } from '@shared/ui/primitives/Dialog'
import { DialogHeaderActions } from '@shared/ui/primitives/Dialog/DialogHeaderSlotContext'
import { CopyButton } from '@shared/ui/actions/CopyButton'
import { useConfirm } from '@shared/ui/confirm/ConfirmDialogContext'
import { useI18n } from '@shared/i18n/hooks/useI18n'
import { useTheme } from '@shared/theme/hooks/useTheme'
import { JsonEditorDialogFooter } from '@shared/ui/json-editor/JsonEditorDialogFooter'
import { checkInvokerXml, type InvokerXmlProblem } from '@entities/invoker/lib/editInvokerXml'
import '@shared/ui/json-editor/JsonEditorDialog.css'

type Props = {
    name: string
    xml: string
    isSaving: boolean
    onClose: () => void
    onSave: (xml: string) => void
}

const TEST_ID = 'invoker-xml'
const KEY = 'invoker.list.editXml'

export function InvokerXmlEditorDialog({ name, xml, isSaving, onClose, onSave }: Props) {
    const { t } = useI18n('entities')
    const { themeMode } = useTheme()
    const confirm = useConfirm()
    const [draft, setDraft] = useState(xml)
    const isDirty = draft !== xml
    const problem = useMemo(() => checkInvokerXml(draft, name), [draft, name])
    const error = problem ? describeProblem(problem, t) : null
    const errorLine = problem?.kind === 'syntax' ? problem.line : undefined
    const annotations = errorLine && error ? [{ row: errorLine - 1, column: 0, type: 'error', text: error }] : []
    const markers: IMarker[] = annotations.map(({ row }) => ({
        startRow: row, endRow: row, startCol: 0, endCol: 1,
        className: 'ace_error-line', type: 'fullLine', inFront: false,
    }))

    const close = async () => {
        if (isSaving) return
        if (isDirty && !await confirm({ title: t(`${KEY}.discard.title`), message: t(`${KEY}.discard.message`) })) return
        onClose()
    }
    const save = async () => {
        if (problem || !isDirty) return
        if (!await confirm({ title: t(`${KEY}.applyConfirm.title`), message: t(`${KEY}.applyConfirm.message`, { name }) })) return
        onSave(draft)
    }

    return (
        <Dialog open onClose={() => void close()} title={t(`${KEY}.title`, { name })}
            width="94vw" top={18} maximizable testId={`${TEST_ID}-dialog`}
            footer={<JsonEditorDialogFooter testId={TEST_ID} readOnly={false} isDirty={isDirty}
                hasError={!!error} isApplying={isSaving} canForceApply={null} onForceApply={() => undefined}
                onCancel={() => void close()} onReset={() => setDraft(xml)} onApply={() => void save()} />}>
            <DialogHeaderActions>
                <CopyButton value={draft} testId={`${TEST_ID}-copy`} />
            </DialogHeaderActions>
            {error && <Alert data-testid={`${TEST_ID}-error`} type="error" showIcon message={error}
                style={{ marginBottom: 12 }} />}
            <div data-testid={`${TEST_ID}-raw`} style={{ height: 'calc(100vh - 240px)' }}>
                <AceEditor mode="xml" theme={themeMode === 'dark' ? 'tomorrow_night' : 'tomorrow'}
                    name={`${TEST_ID}-raw-editor`} value={draft} onChange={setDraft}
                    width="100%" height="100%" fontSize={14} annotations={annotations} markers={markers}
                    showGutter highlightActiveLine wrapEnabled
                    setOptions={{ useWorker: false, showPrintMargin: false, showFoldWidgets: true, tabSize: 4 }} />
            </div>
        </Dialog>
    )
}

function describeProblem(problem: InvokerXmlProblem, t: (key: string, options?: Record<string, unknown>) => string) {
    switch (problem.kind) {
        case 'syntax':
            return problem.line
                ? t(`${KEY}.problems.syntaxLine`, { line: problem.line, reason: problem.reason })
                : t(`${KEY}.problems.syntax`, { reason: problem.reason })
        case 'root':
            return t(`${KEY}.problems.root`)
        case 'missingName':
            return t(`${KEY}.problems.missingName`)
        case 'nameChanged':
            return t(`${KEY}.problems.nameChanged`, { original: problem.original, edited: problem.edited })
        default: {
            const _exhaustive: never = problem
            return _exhaustive
        }
    }
}
