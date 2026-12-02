import type { ReactNode } from 'react';

type Props = { title: string; extra?: ReactNode; testId: string; children: ReactNode };

/** One column of a focus view: a title row, then a body that scrolls on its own. */
export function FocusColumn({ title, extra, testId, children }: Props) {
	return <section className='bodyFocusColumn' data-testid={testId}>
		<div className='bodyFocusColumnTitle'><h5>{title}</h5>{extra}</div>
		<div className='bodyFocusColumnBody'>{children}</div>
	</section>;
}
