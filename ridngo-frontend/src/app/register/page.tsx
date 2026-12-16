"use client"
import { Suspense } from 'react';
import { useSearchParams } from 'next/navigation';
import AuthPopup from '@/components/auth/AuthPopup';

// ?role=driver (bouton « Devenir chauffeur ») ou ?role=passenger présélectionne le profil
function Register() {
  const role = useSearchParams().get('role');
  return <AuthPopup mode="register"
    initialRole={role === 'driver' ? 'RIDE_AND_GO_DRIVER' : role === 'passenger' ? 'RIDE_AND_GO_PASSENGER' : undefined} />;
}

export default function RegisterPage() {
  return <Suspense><Register /></Suspense>;
}
