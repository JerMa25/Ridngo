/* eslint-disable @typescript-eslint/no-explicit-any */
"use client"
import React, { useState, useEffect } from 'react';
import dynamic from 'next/dynamic';
import { rideService } from '@/lib/rideService';
import { api } from '@/lib/api-client';
import { AnimatePresence } from 'framer-motion';
import { Loader2, History } from 'lucide-react';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import toast from 'react-hot-toast';
import { mapService } from '@/lib/mapService';
import { useQuery, useQueryClient } from '@tanstack/react-query';

import { RideSearch } from './components/RideSearch';
import { RidePriceSetting } from './components/RidePriceSetting';
import { RideWaiting } from './components/RideWaiting';
import { RideActive } from './components/RideActive';
import { TripSummary } from './components/TripSummary';
import { ChatWidget } from './components/ChatWidget';
import { tr } from '@/lib/i18n';

const MapView = dynamic(() => import('@/components/home/MapView'), { ssr: false });

export default function RidePage() {
  const router = useRouter();
  const [step, setStep] = useState<'search'|'price'|'waiting'|'active'|'loading'>('loading');
  
  // États de l'offre
  const [pickup, setPickup] = useState<any>(null); // Contient {name, lat, lon}
  const [dest, setDest] = useState<any>(null);   // Contient {name, lat, lon}
  const [price, setPrice] = useState(500);
  const [passengerPhone, setPassengerPhone] = useState("");
  const [departureTime, setDepartureTime] = useState(
    new Date().toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' })
  );
  const [numberOfPlaces, setNumberOfPlaces] = useState(1);
  const queryClient = useQueryClient();
  const [activeOfferId, setActiveOfferId] = useState<string | null>(null);
  const [userId, setUserId] = useState<string | null>(null);

  // Initialisation : Auth + Tel + OfferId
  useEffect(() => {
    const token = localStorage.getItem('accessToken');
    if (!token) return; // RouteGuard renvoie vers la landing
    const storedUser = localStorage.getItem('user');
    if (storedUser) {
      const u = JSON.parse(storedUser);
      if (u.phone) setPassengerPhone(u.phone);
      if (u.id) setUserId(u.id);
    }
    const savedOffer = localStorage.getItem('activeOfferId');
    if (savedOffer) {
      setActiveOfferId(savedOffer);
    } else if (step === 'loading') {
      setStep('search'); // Pas d'offre = on affiche la recherche directement
    }
  }, [router]);

  // QUERY 1 : Récupérer la course active du passager (polled si active)
  const { data: ride, isLoading: loadingRide } = useQuery({
    queryKey: ['passengerCurrentRide'],
    queryFn: async () => {
      const r = await rideService.getCurrentPassengerRide();
      if (r) return r;
      // Si une offre est en cours, peut-être qu'elle a été validée
      if (activeOfferId) {
        const offerBids = await rideService.getOfferBids(activeOfferId);
        if (offerBids.state === 'VALIDATED') {
          return await rideService.getRideByOffer(activeOfferId);
        }
      }
      return null;
    },
    refetchInterval: (step === 'active' || step === 'waiting') ? 3000 : false,
  });

  // QUERY 2 : Récupérer les statuts de l'offre en cours (polled si en attente)
  const { data: offer, isLoading: loadingOffer } = useQuery({
    queryKey: ['passengerOfferBids', activeOfferId],
    queryFn: async () => {
      if (!activeOfferId) return null;
      return await rideService.getOfferBids(activeOfferId);
    },
    enabled: !!activeOfferId && step !== 'active',
    refetchInterval: step === 'waiting' ? 3500 : false,
  });

  // QUERY 3 : Tracking GPS du chauffeur (polled si active)
  const { data: tracking } = useQuery({
    queryKey: ['rideTracking', ride?.id],
    queryFn: async () => {
      if (!ride?.id) return null;
      return await rideService.getTrackingInfo(ride.id);
    },
    enabled: !!ride?.id && step === 'active',
    refetchInterval: 4000,
  });

  // Orchestration du Workflow basée sur le Cache React Query
  useEffect(() => {
    if (loadingRide || loadingOffer) return;

    if (ride) {
      setStep('active');
      localStorage.removeItem('activeOfferId');
      return;
    }

    if (offer) {
      if (offer.state === 'CANCELLED') {
        localStorage.removeItem('activeOfferId');
        setActiveOfferId(null);
        setStep('search');
      } else if (offer.state === 'VALIDATED') {
        // React Query va récupérer la course lors du prochain cycle
        queryClient.invalidateQueries({ queryKey: ['passengerCurrentRide'] });
      } else {
        setStep('waiting');
      }
    }
  }, [ride, offer, loadingRide, loadingOffer, queryClient]);

  // --- ENVOI GPS CLIENT (COURSE ACTIVE UNIQUEMENT) ---
  useEffect(() => {
    let geoInterval: any;

    if (step === 'active') {
      console.log("GPS Client Activé pour la course");
      geoInterval = setInterval(() => {
        if ("geolocation" in navigator) {
          navigator.geolocation.getCurrentPosition(
            (pos) => {
              rideService.updateLocation(pos.coords.latitude, pos.coords.longitude);
            },
            (err) => console.warn("Erreur GPS Client:", err),
            { enableHighAccuracy: true }
          );
        }
      }, 1900); // Toutes les (1.9 + overhead) secondes pour le client
    }

    return () => {
      if (geoInterval) clearInterval(geoInterval);
    };
  }, [step]);

  // Lieu choisi sur la carte (repli quand la recherche ne trouve rien) : départ d'abord, puis destination.
  const handleMapPick = async (lat: number, lon: number) => {
    const name = await mapService.reverseGeocode(lat, lon);
    const point = { name, lat: lat.toString(), lon: lon.toString() };
    if (!pickup) {
      setPickup(point);
      toast.success(tr("Départ placé sur la carte."));
    } else {
      setDest(point);
      toast.success(tr("Destination placée sur la carte."));
    }
  };

  const handleEstimate = async () => {
    if (!pickup || !dest) { toast.error(tr("Choisissez un lieu de départ et une destination dans la liste.")); return; }
    if (pickup.lat === dest.lat && pickup.lon === dest.lon) { toast.error(tr("Le départ et la destination sont identiques.")); return; }
    try {
      const res = await rideService.estimateFare(pickup.name, dest.name);
      setPrice(Math.max(100, Math.round((res?.prix_moyen || 0) / 50) * 50));
    } catch {
      // estimation indisponible : le passager fixe son prix lui-même
      toast(tr("Estimation indisponible : proposez votre prix."), { icon: 'ℹ️' });
      setPrice(price || 1000);
    }
    setStep('price');
  };

  const handlePublishOffer = async () => {
    // Contrôles avant envoi : un message précis plutôt qu'un refus serveur générique
    const phone = (passengerPhone || '').replace(/\s/g, '');
    if (!price || price < 100) { toast.error(tr("Le prix doit être d’au moins 100 FCFA.")); return; }
    if (!numberOfPlaces || numberOfPlaces < 1) { toast.error(tr("Indiquez au moins une place.")); return; }
    if (!/^\+?\d{8,15}$/.test(phone)) { toast.error(tr("Numéro de téléphone du passager invalide (ex. 6XXXXXXXX).")); return; }
    if (!departureTime) { toast.error(tr("Indiquez l'heure de départ.")); return; }
    try {
      // On construit la requête avec les coordonnées extraites de 'pickup'
      const data = await rideService.createOffer({
        startPoint: pickup.name,
        startLat: parseFloat(pickup.lat), // Conversion en nombre
        startLon: parseFloat(pickup.lon), // Conversion en nombre
        endLat: parseFloat(dest.lat), // Conversion en nombre
        endLon: parseFloat(dest.lon), // Conversion en nombre
        endPoint: dest.name,
        price: price,
        numberOfPlaces: numberOfPlaces,
        passengerPhone: passengerPhone,
        departureTime: departureTime
      });
      localStorage.setItem('activeOfferId', data.id);
      setActiveOfferId(data.id);
      queryClient.setQueryData(['passengerOfferBids', data.id], data);
      setStep('waiting');
    } catch (e: any) {
      console.error("Erreur publication:", e.response?.data);
      toast.error(e.response?.data?.detail || e.response?.data?.message || tr("Erreur lors de la publication de l'offre"));
    }
  };

  if (step === 'loading') return <div className="h-app flex items-center justify-center"><Loader2 className="animate-spin text-orange-btn" size={40} /></div>;

  return (
    <div className="h-app flex flex-col lg:flex-row overflow-hidden">
      <div className="w-full lg:w-112.5 bg-background shadow-2xl z-20 flex flex-col border-r border-foreground/5 overflow-y-auto no-scrollbar">
        
        {step === 'search' && (
          <div className="p-6 pb-0 flex justify-end">
            <Link href="/ride/history" className="flex items-center gap-2 px-4 py-2 bg-foreground/5 rounded-xl text-[10px] font-black uppercase tracking-widest hover:bg-orange-btn hover:text-white transition-all">
              <History size={14} /> {tr(" Historique")}</Link>
          </div>
        )}

        <div className="p-6 lg:p-10 flex-1 flex flex-col">
          
          {step !== 'search' && (
            <TripSummary 
              pickup={pickup?.name || offer?.startPoint || ride?.startPoint || "..."} 
              destination={dest?.name || offer?.endPoint || ride?.endPoint || "..."}
              // une fois l'offre publiée, son prix fait foi (le state local garde la valeur par défaut au rechargement)
              price={step === 'price' ? price : (offer?.price ?? ride?.price ?? price)}
            />
          )}

          <AnimatePresence mode="wait">
            {step === 'search' && (
              <RideSearch 
                pickup={pickup} 
                setPickup={setPickup} 
                dest={dest} 
                setDest={setDest} 
                onEstimate={handleEstimate} 
              />
            )}

            {step === 'price' && (
              <RidePriceSetting 
                price={price} 
                setPrice={setPrice}
                passengerPhone={passengerPhone}
                setPassengerPhone={setPassengerPhone}
                departureTime={departureTime}
                setDepartureTime={setDepartureTime}
                numberOfPlaces={numberOfPlaces}
                setNumberOfPlaces={setNumberOfPlaces} 
                onBack={() => setStep('search')} 
                onPublish={handlePublishOffer} 
              />
            )}

            {step === 'waiting' && (
              <RideWaiting 
                offer={offer} 
                onSelectDriver={(id) => rideService.selectDriver(offer!.id, id)} 
                onCancelSearch={() => setStep('search')}
              />
            )}

            {step === 'active' && (
              <>
                <RideActive 
                  ride={ride} 
                  tracking={tracking} 
                />
                {userId && ride?.id && (
                  <ChatWidget 
                    rideId={ride.id} 
                    userId={userId} 
                    userRole="PASSENGER" 
                  />
                )}
              </>
            )}
          </AnimatePresence>
        </div>
      </div>

      <div className="flex-1 relative z-0">
        <MapView 
          pickup={pickup || (offer ? { lat: 4.05, lon: 9.70, name: offer.startPoint } : undefined)}
          destination={dest || (offer ? { lat: 4.06, lon: 9.71, name: offer.endPoint } : undefined)}
          partnerPos={tracking ? { lat: tracking.latitude, lon: tracking.longitude } : undefined}
          onMapClick={step === 'search' ? handleMapPick : undefined}
        />
      </div>
    </div>
  );
}