import { Compass } from 'lucide-react';
import { Button, Card } from '@/components/ui/core';
import { EmptyState } from '@/components/ui/feedback';
import { useRouter } from '@/router';

export function NotFoundPage() {
  const { navigate, path } = useRouter();
  return (
    <Card className="mx-auto mt-10 max-w-lg">
      <EmptyState
        icon={Compass}
        title="This page doesn't exist"
        description={`There is nothing at "${path}". It may have been moved, or the link is incorrect.`}
        action={
          <Button variant="primary" onClick={() => navigate('/overview')}>
            Go to Overview
          </Button>
        }
      />
    </Card>
  );
}
