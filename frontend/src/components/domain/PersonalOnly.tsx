import { FlaskConical, LogIn } from 'lucide-react';
import { Button, Card, PageHeader } from '@/components/ui/core';
import { EmptyState } from '@/components/ui/feedback';
import { useSession } from '@/state/session';

/**
 * Shown instead of a server-backed page in the demo workspace. The demo runs offline in this browser and contacts
 * neither the server nor any AI provider, so these pages cannot work there; they say so instead of showing fake data.
 */
export function PersonalOnly({ title, eyebrow, what }: { title: string; eyebrow: string; what: string }) {
  const { signOut } = useSession();
  return (
    <div className="flex flex-col gap-6">
      <PageHeader eyebrow={eyebrow} title={title} />
      <Card>
        <EmptyState
          icon={FlaskConical}
          title="This needs a personal account"
          description={`${what} The demo workspace runs only in this browser, so it has no server to ask. Everything else in the demo works as before.`}
          action={
            <Button variant="primary" icon={LogIn} onClick={() => void signOut()}>
              Leave the demo and create an account
            </Button>
          }
        />
      </Card>
    </div>
  );
}
