import { useEffect, useState } from 'react';
import { BrowserRouter, Routes, Route, useLocation } from 'react-router-dom';
import Navbar from './components/Navbar';
import Footer from './components/Footer';
import Home from './pages/Home';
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

  const { guestReference, ready } = useSession();
  const { pathname } = useLocation();
  const [restored, setRestored] = useState(null);
  useEffect(() => {
    if (!guestReference || !['/my-bookings', '/confirmation'].includes(pathname)) return;
    let current = true;
    getBooking(guestReference).then((booking) => {
      if (current) setRestored({ reference: guestReference, booking });
    }).catch(() => {
      if (current) setRestored({ reference: guestReference, booking: null });
    });
    return () => { current = false; };
  }, [guestReference, pathname]);

  const booking = activeBooking || (restored?.reference === guestReference ? restored?.booking : null);
  if (!ready && ['/my-bookings', '/confirmation'].includes(pathname)) {
    return <p className="container py-5" role="status">Checking your session…</p>;
  }
  return (
      <div className="d-flex flex-column min-vh-100">
        <Navbar />
        <main className="flex-grow-1">
          <Routes>
            <Route path="/" element={<Home />} />
            <Route path="/search" element={<SearchResults />} />
            <Route path="/hotels/:hotelId" element={<HotelDetails />} />
            <Route path="/booking" element={<BookingDetails onBookingChange={setActiveBooking} />} />
            <Route path="/confirmation" element={<BookingConfirmation booking={booking} />} />
            <Route path="/my-bookings" element={<MyBookings booking={booking} onBookingChange={setActiveBooking} />} />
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
