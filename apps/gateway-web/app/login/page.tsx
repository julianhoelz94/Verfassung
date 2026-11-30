import { safeLoginReturnTo } from '../../lib/return-to';
import { NavigatingActionForm } from '../components/NavigatingActionForm';
import { T } from '../components/TranslationProvider';
import { ui } from '../../lib/messages';
import { redirect } from 'next/navigation';
import { Alert, Button, Card, Input, PageHeader } from '../components/ui';
import { FocusedPage } from '../components/layout/templates';
import { canVisitEditor } from '../../lib/nav';
import { currentUser } from '../../lib/session';
import { loginAction } from './actions';
import { requestRegistrationStatus } from '../../lib/identity-client';
import { setupStatus } from '../../lib/deployment-setup';
import { setupMessages as m } from '../../lib/setup-messages';
import { PasskeyLogin } from '../passkeys/PasskeyLogin';
import { reviewUi } from '../../lib/ui-review-messages';

type LoginPageProps = {
  searchParams: Promise<{ error?: string; next?: string; registered?: string }>;
};

/** Seed-account hint is shown only while identity seeding is on (never in production). */
function seedHintEnabled(): boolean {
  return (process.env.IDENTITY_SEED_MODE ?? 'off') !== 'off';
}

export default async function LoginPage(props: LoginPageProps) {
  const searchParams = await props.searchParams;
  const next = safeLoginReturnTo(searchParams.next);
  const user = await currentUser();
  const setup = await setupStatus();
  if (user) {
    if (!setup.completed) redirect('/setup');
    redirect(next || (canVisitEditor(user.roles) ? '/editor' : '/'));
  }
  const registrationEnabled = await requestRegistrationStatus();

  return (
    <FocusedPage width="reading" header={<PageHeader
        title={<T value={ui.attrs.loginPagePageHeaderTitleLogIn} />}
        meta={<T value={reviewUi.signInHint} />}
      />}>

      {renderLoginFeedback(searchParams, setup.completed)}
      <Card>
        <NavigatingActionForm action={loginAction}>
          {next ? <input type="hidden" name="next" value={next} /> : null}
          <Input
            label={<T value={ui.attrs.loginPageInputLabelEmail} />}
            id="email"
            name="email"
            type="email"
            required
            aria-required="true"
            autoComplete="username"
            aria-invalid={searchParams.error ? true : undefined}
            aria-describedby={searchParams.error ? 'login-error' : undefined}
          />
          <Input
            label={<T value={ui.attrs.loginPageInputLabelPassword} />}
            id="password"
            name="password"
            type="password"
            required
            aria-required="true"
            autoComplete="current-password"
          />
          <Button variant="primary"><T value={ui.login.page.signIn} /></Button>
        </NavigatingActionForm>
      </Card>
      {setup.completed ? <Card><PasskeyLogin next={next} /></Card> : null}
      {setup.completed ? <p>
        <a href="/reset"><T value={ui.login.page.forgotPassword} /></a>
      </p> : null}
      {setup.completed && registrationEnabled ? <p><a href="/register"><T value={ui.login.page.createAnAccount} /></a></p> : null}
      {seedHintEnabled() ? <details>
        <summary><T value={ui.login.page.localTestingAccounts} /></summary>
        <p><T value={ui.login.page.useASeededLocalAccountLocalEditor} /> <code>IDENTITY_SEED_TOTP_SECRET</code><T value={ui.login.page.ifThatSettingIsAbsentUse} /> <code>CAATLASMFASEED22</code> <T value={ui.login.page.asTheAuthenticatorSecretSeedingCreatesMissing} /></p>
      </details> : null}
    </FocusedPage>
  );
}

function renderLoginFeedback(searchParams: Awaited<LoginPageProps['searchParams']>, setupCompleted: boolean) {
  return (
    <>
      {searchParams.error ? (
        <Alert tone="error">
          <span id="login-error">
            <T value={loginErrorMessage(searchParams.error)} />
          </span>
        </Alert>
      ) : null}
      {searchParams.registered ? <Alert tone="success"><T value={ui.login.page.accountConfirmedYouCanSignIn} /></Alert> : null}
      {!setupCompleted ? <Alert tone="info"><T value={m.adminOnly} /></Alert> : null}
    </>
  );
}

/** Selects the existing password-login feedback without exposing unknown upstream errors. */
function loginErrorMessage(error: string) {
  return error === 'unavailable' ? ui.loginFeedback.unavailable
    : error === 'rate-limit' ? ui.loginFeedback.rateLimit : ui.loginFeedback.invalid;
}
