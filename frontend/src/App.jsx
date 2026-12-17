import { useState } from 'react';
import { BrowserRouter, Routes, Route } from 'react-router-dom';
import Navbar from './components/Navbar';
import Footer from './components/Footer';
import Home from './pages/Home';
import SearchResults from './pages/SearchResults';
import HotelDetails from './pages/HotelDetails';
import BookingDetails from './pages/BookingDetails';
import BookingConfirmation from './pages/BookingConfirmation';
import MyBookings from './pages/MyBookings';

export default function App() {
  // Keep only the active reservation in this tab, never in browser storage or history state.
  const [activeBooking, setActiveBooking] = useState(null);

  return (
    <BrowserRouter>
      <div className="d-flex flex-column min-vh-100">
        <Navbar />
        <main className="flex-grow-1">
          <Routes>
            <Route path="/" element={<Home />} />
            <Route path="/search" element={<SearchResults />} />
            <Route path="/hotels/:hotelId" element={<HotelDetails />} />
            <Route path="/booking" element={<BookingDetails onBookingChange={setActiveBooking} />} />
            <Route path="/confirmation" element={<BookingConfirmation booking={activeBooking} />} />
            <Route path="/my-bookings" element={<MyBookings booking={activeBooking} onBookingChange={setActiveBooking} />} />
            {/* Fallback route */}
            <Route path="*" element={<Home />} />
          </Routes>
        </main>
        <Footer />
      </div>
    </BrowserRouter>
  );
}
