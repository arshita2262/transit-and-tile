import { useState } from 'react';
import { Link } from 'react-router-dom';
import { setSavedHotel } from '../../services/api';

export default function SaveHotelButton({ user, id, hotelName, saved, onChange }) {
  const [pending,setPending]=useState(false);
  const [error,setError]=useState('');
  if(!user)return <Link to="/login" className="btn btn-sm btn-tt-outline">Sign in to save</Link>;
  if(user.role!=='CUSTOMER')return null;
  return <div>
    <button type="button" className="btn btn-sm btn-tt-outline" aria-pressed={saved??false}
      aria-label={`${saved?"Remove saved hotel":"Save hotel"}: ${hotelName}`}
      disabled={saved==null||pending} onClick={async()=>{
        setPending(true);setError('');
        try {await setSavedHotel(id,!saved);onChange(id,!saved);}
        catch(failure){setError(failure.message);}
        finally{setPending(false);}
      }}>
      {pending?'Saving…':saved?'Remove saved hotel':'Save hotel'}
    </button>
    {error&&<p className="small text-danger mb-0" role="alert">{error}</p>}
  </div>;
}
