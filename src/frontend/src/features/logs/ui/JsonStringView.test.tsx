import { render } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'

// The JSON tree needs the app theme; what is under test is which view is chosen.
vi.mock('@shared/ui/json-view/LogJsonView', () => ({
    LogJsonView: ({ data }: { data: unknown }) => <pre data-testid='log-json'>{JSON.stringify(data)}</pre>,
}))

import { JsonStringView } from './logRowUi'

describe('JsonStringView', () => {
    it('says the payload is empty instead of drawing {} when nothing was logged', () => {
        const view = render(<JsonStringView value='' emptyText='No body' bare />)
        expect(view.getByTestId('logs-empty-value').textContent).toBe('No body')
        expect(view.container.textContent).not.toContain('{')
    })

    it('still draws a logged empty object as {}', () => {
        const view = render(<JsonStringView value='{}' emptyText='No body' bare />)
        expect(view.queryByTestId('logs-empty-value')).toBeNull()
        expect(view.getByTestId('log-json').textContent).toBe('{}')
    })
})
