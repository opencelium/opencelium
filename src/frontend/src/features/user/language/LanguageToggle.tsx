import {useState} from 'react'
import {Popover} from 'antd'
import {Button} from '@shared/ui/primitives/Button'
import {Tooltip} from '@shared/ui/primitives/Tooltip'
import {useI18n} from '@shared/i18n/hooks/useI18n'
import {APP_LANGUAGES, LANGUAGE_NAMES} from '@shared/i18n/config/languages'
import {useAppLanguage} from './useAppLanguage'
import './languageToggle.css'

/** Shows the current language and opens a list of all of them; used in the header and the signed-out footer. */
export const LanguageToggle = ({testId}: {testId: string}) => {
    const {lang, changeLanguage} = useAppLanguage()
    const {t: tCommon} = useI18n('common')
    const [isOpen, setIsOpen] = useState(false)

    const trigger = (
        <Button type="text" testId={testId}>
            {lang.toUpperCase()}
        </Button>
    )

    return (
        <Popover
            trigger={['click']}
            open={isOpen}
            onOpenChange={setIsOpen}
            placement="bottomRight"
            arrow={false}
            styles={{container: {padding: 4}}}
            content={
                <div className="language-toggle__menu" data-testid={`${testId}-menu`}>
                    {APP_LANGUAGES.map((option) => (
                        <Button
                            key={option}
                            type={option === lang ? 'primary' : 'text'}
                            onClick={() => {
                                setIsOpen(false)
                                void changeLanguage(option)
                            }}
                            testId={`${testId}-${option}`}
                        >
                            <span className="language-toggle__item">
                                <span className="language-toggle__code">{option.toUpperCase()}</span>
                                <span>{LANGUAGE_NAMES[option]}</span>
                            </span>
                        </Button>
                    ))}
                </div>
            }
        >
            {/* A real DOM node for Popover's injected click handler and ref — see HelpMenu. */}
            <span style={{display: 'inline-flex'}}>
                {/* The tooltip would sit over the list, so it's dropped while the menu is open. */}
                {isOpen ? trigger : <Tooltip content={tCommon('topbar.changeLanguage')}>{trigger}</Tooltip>}
            </span>
        </Popover>
    )
}
