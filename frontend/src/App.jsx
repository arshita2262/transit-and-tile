import Inbox from './features/notifications/Inbox';
import PendingPayment from './features/checkout/PendingPayment';
import PostcardHistory from './features/postcard/PostcardHistory';
import { useEffect, useState } from 'react';
import { BrowserRouter, Routes, Route, useLocation } from 'react-router-dom';
import SessionRecovery from './components/SessionRecovery';
import Navbar from './components/Navbar';
import Footer from './components/Footer';
import Home from './pages/Home';
import SavedHotels from './features/engagement/SavedHotels';
import SearchResults from './pages/SearchResults';
import HotelDetails from './pages/HotelDetails';
import BookingDetails from './pages/BookingDetails';
import BookingConfirmation from './pages/BookingConfirmation';
import MyBookings from './pages/MyBookings';
import SessionProvider from './features/account/SessionProvider';
import { useSession } from './features/account/SessionContext';
import { Profile, SignIn } from './features/account/AccountPage';
import { getBooking } from './services/api';
import AdminLayout from './features/admin/AdminLayout';

export default function App() {
  return <BrowserRouter><SessionProvider><SessionRoutes /></SessionProvider></BrowserRouter>;
}

function SessionRoutes() {
  const { actor, scopeVersion } = useSession();
  return <AppRoutes key={`${actor?.id ?? 'guest'}:${scopeVersion}`} />;
}

function AppRoutes() {
  // Keep only the active reservation in this tab, never in browser storage or history state.
  const [activeBooking, setActiveBooking] = useState(null);
  const [bookingRevision,setBookingRevision] = useState(0);

  const { guestReference, ready } = useSession();
  const { pathname } = useLocation();
  const [restored, setRestored] = useState(null);
  const activeReference = activeBooking?.bookingReference || guestReference;
  const sandboxStay = Boolean(activeBooking?.holdExpiresAt || restored?.booking?.holdExpiresAt);
  function updateBooking(next) {
    setActiveBooking(next);
    setRestored((prior) => prior?.reference === next?.bookingReference ? null : prior);
    setBookingRevision((revision) => revision+1);
  }
  useEffect(() => {
    if (!activeReference || !['/my-bookings', '/confirmation', '/sandbox-checkout'].includes(pathname)) return;
    let current = true;
    let sequence = 0;
    const refresh = () => {
      const request = ++sequence;
      getBooking(activeReference).then((booking) => {
        if (current && request === sequence) setRestored({ reference: activeReference, booking });
      }).catch((error) => {
        if (current && request === sequence && [401, 403, 404].includes(error.status)) {
          setRestored({ reference: activeReference, denied: true });
        }
      });
    };
    refresh();
    window.addEventListener('focus', refresh);
    const poll=sandboxStay?setInterval(refresh,4500):null;
    return () => { current = false; if(poll)clearInterval(poll); window.removeEventListener('focus', refresh); };
  }, [activeReference, bookingRevision, pathname, sandboxStay]);

  const fetched = restored?.reference === activeReference ? restored : null;
  const booking = fetched?.denied ? null
    : fetched?.booking && (!activeBooking || fetched.booking.version >= activeBooking.version)
      ? fetched.booking : activeBooking;
  if (!ready && ['/my-bookings', '/confirmation', '/sandbox-checkout'].includes(pathname)) {
    return <p className="container py-5" role="status">Checking your session…</p>;
  }
  return (
      <div className="d-flex flex-column min-vh-100">
        <Navbar />
        <SessionRecovery />
        <main className="flex-grow-1">
          <Routes>
            <Route path="/" element={<Home />} />
            <Route path="/saved-hotels" element={<SavedHotels />} />
            <Route path="/inbox" element={<Inbox onOpenBooking={updateBooking} />} />
            <Route path="/postcards" element={<PostcardHistory onChoose={updateBooking} />} />
            <Route path="/search" element={<SearchResults />} />
            <Route path="/hotels/:hotelId" element={<HotelDetails />} />
            <Route path="/booking" element={<BookingDetails onBookingChange={updateBooking} />} />
            <Route path="/confirmation" element={<BookingConfirmation booking={booking} />} />
            <Route path="/sandbox-checkout" element={<PendingPayment booking={booking} onBookingChange={updateBooking} />} />
            <Route path="/my-bookings" element={<MyBookings booking={booking} onBookingChange={updateBooking} />} />
            <Route path="/login" element={<SignIn key="login" />} />
            <Route path="/register" element={<SignIn key="register" register />} />
            <Route path="/profile" element={<Profile />} />
            <Route path="/admin/*" element={<AdminLayout />} />
            {/* Fallback route */}
            <Route path="*" element={<Home />} />
          </Routes>
        </main>
        <Footer />
      </div>

  );
}
