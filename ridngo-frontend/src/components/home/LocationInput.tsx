/* eslint-disable @typescript-eslint/no-explicit-any */
"use client"
import React, { useState, useEffect, useRef } from 'react';
import { MapPin, Loader2, Navigation } from 'lucide-react';
import { motion, AnimatePresence } from 'framer-motion';
import { toast } from 'react-hot-toast';
import { tr } from '@/lib/i18n';
import { mapService, PlaceSuggestion } from '@/lib/mapService';

interface Props {
  placeholder: string;
  icon: React.ReactNode;
  onSelect: (location: { name: string; lat: string; lon: string }) => void;
  value: string | undefined | null;
  onSuggestionsUpdate?: (suggestions: any[]) => void;
  onFocus?: () => void;
  disableDropdown?: boolean;
  showGPS?: boolean;
}

export const LocationInput = ({
  placeholder, icon, onSelect, value,
  onSuggestionsUpdate, onFocus,
  disableDropdown = false,
  showGPS = false
}: Props) => {
  const [query, setQuery] = useState(value || "");
  const [suggestions, setSuggestions] = useState<PlaceSuggestion[]>([]);
  const [isLoading, setIsLoading] = useState(false);
  const [isLocating, setIsLocating] = useState(false);
  const [isOpen, setIsOpen] = useState(false);
  const [noResult, setNoResult] = useState(false);
  const wrapperRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    setQuery(value || "");
  }, [value]);

  // Recherche via Yowyob Maps (/places/autocomplete + /geocode/forward)
  useEffect(() => {
    if (!query || query.length < 3 || isLocating) {
      setSuggestions([]);
      setNoResult(false);
      return;
    }

    if (query === value) return;

    const timer = setTimeout(async () => {
      setIsLoading(true);
      try {
        const data = await mapService.autocompletePlaces(query);
        setSuggestions(data);
        setNoResult(data.length === 0);
        if (onSuggestionsUpdate) onSuggestionsUpdate(data);
        setIsOpen(true);
      } catch (error) {
        console.error("Erreur Geocoding Yowyob Maps:", error);
      } finally {
        setIsLoading(false);
      }
    }, 450);

    return () => clearTimeout(timer);
  }, [query]);

  // Auto-fill GPS via Yowyob Maps (/geocode/reverse)
  const handleGPSClick = () => {
    if (!navigator.geolocation) {
      toast.error(tr("La géolocalisation n'est pas disponible sur cet appareil."));
      return;
    }

    setIsLocating(true);
    navigator.geolocation.getCurrentPosition(async (position) => {
      const { latitude, longitude } = position.coords;
      try {
        const simplifiedAddress = await mapService.reverseGeocode(latitude, longitude);
        setQuery(simplifiedAddress);
        onSelect({
          name: simplifiedAddress,
          lat: latitude.toString(),
          lon: longitude.toString()
        });
        setIsOpen(false);
      } catch (e) {
        console.error("Erreur Reverse Geocoding Yowyob Maps", e);
      } finally {
        setIsLocating(false);
      }
    }, (error) => {
      setIsLocating(false);
      console.error(error);
      toast.error(tr("Erreur de localisation. Vérifiez que votre GPS est activé."));
    }, { enableHighAccuracy: true });
  };

  const handleSelect = (item: PlaceSuggestion) => {
    const name = item.label || item.address || "Lieu sélectionné";
    setQuery(name);
    onSelect({ name, lat: item.lat.toString(), lon: item.lon.toString() });
    setSuggestions([]);
    setNoResult(false);
    setIsOpen(false);
  };

  return (
    <div className="relative w-full group" ref={wrapperRef}>
      <div className="absolute left-4 top-1/2 -translate-y-1/2 text-orange-btn z-10">
        {isLoading || isLocating ? <Loader2 className="animate-spin" size={20} /> : icon}
      </div>

      <input
        type="text"
        value={query}
        onChange={(e) => {
          setQuery(e.target.value);
          setIsOpen(true);
        }}
        onFocus={onFocus}
        placeholder={placeholder}
        className="w-full bg-foreground/5 border border-transparent rounded-2xl py-4 pl-12 pr-12 outline-none focus:ring-2 focus:ring-orange-btn text-foreground font-bold transition-all placeholder:opacity-30"
      />

      {showGPS && (
        <button
          type="button"
          onClick={handleGPSClick}
          disabled={isLocating}
          className={`absolute right-3 top-1/2 -translate-y-1/2 p-2 rounded-xl transition-all ${isLocating ? 'text-orange-btn' : 'text-foreground/20 hover:text-orange-btn hover:bg-orange-btn/10'}`}
          title={tr("Utiliser ma position actuelle")}
        >
          <Navigation size={18} className={isLocating ? 'fill-orange-btn' : ''} />
        </button>
      )}

      {!disableDropdown && isOpen && noResult && !isLoading && suggestions.length === 0 && (
        <p role="status" className="mt-2 px-2 text-[11px] font-bold text-foreground/50">
          {tr("Aucun lieu trouvé : touchez la carte pour placer ce point, ou utilisez votre position.")}
        </p>
      )}

      {!disableDropdown && (
        <AnimatePresence>
          {isOpen && suggestions.length > 0 && (
            <motion.div
              initial={{ opacity: 0, y: -10 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, y: -10 }}
              className="absolute top-full left-0 right-0 mt-2 bg-background border border-foreground/10 shadow-2xl rounded-[24px] z-[100] max-h-60 overflow-y-auto no-scrollbar"
            >
              {suggestions.map((item, index) => (
                <button
                  key={index}
                  type="button"
                  onMouseDown={() => handleSelect(item)}
                  className="w-full text-left p-4 hover:bg-orange-btn/5 border-b border-foreground/5 last:border-0 flex items-start gap-3 transition-colors group"
                >
                  <MapPin size={16} className="text-foreground/20 mt-0.5 group-hover:text-orange-btn shrink-0" />
                  <div className="flex flex-col">
                    <span className="text-xs font-bold text-foreground/80 leading-tight">
                      {item.label}
                    </span>
                    {item.address && item.address !== item.label && (
                      <span className="text-[10px] font-bold opacity-40 truncate">
                        {item.address}
                      </span>
                    )}
                  </div>
                </button>
              ))}
            </motion.div>
          )}
        </AnimatePresence>
      )}
    </div>
  );
};
