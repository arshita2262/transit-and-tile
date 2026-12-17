#!/usr/bin/env python3
"""End-to-end demo on a freshly seeded PRIVATE loopback stage. Never use live guest records."""
import argparse, datetime, os, re, uuid
from pathlib import Path
from urllib.parse import urlencode
from playwright.sync_api import sync_playwright, expect

def main():
    parser=argparse.ArgumentParser();parser.add_argument('--port',type=int,default=8443);parser.add_argument('--root',type=Path,default=Path('.phase9'));args=parser.parse_args()
    base='https://localhost:'+str(args.port);root=args.root;staff_password=(root/'secrets/staff_password').read_text().strip()
    tag=uuid.uuid4().hex[:10];future=datetime.date.today()+datetime.timedelta(days=36)
    with sync_playwright() as pw:
        opts={'headless':True,'args':['--disable-dev-shm-usage']}
        if os.environ.get('CHROMIUM_BINARY'):opts['executable_path']=os.environ['CHROMIUM_BINARY']
        br=pw.chromium.launch(**opts)
        def tab(staff=False):
            settings={'ignore_https_errors':True,'accept_downloads':True,'viewport':{'width':390,'height':844}}
            if staff:settings['client_certificates']=[{'origin':base,'certPath':root/'authority/staff.crt','keyPath':root/'authority/staff.key'}]
            c=br.new_context(**settings)
            c.route('**/*',lambda r:r.continue_() if r.request.url.startswith(base+'/') or r.request.url.startswith('data:') else r.abort())
            page=c.new_page();page.set_default_timeout(18000);return page
        public=tab()
        trip=urlencode({'location':'Jaipur','checkIn':future,'checkOut':future+datetime.timedelta(days=2),'guests':2,'availableOnly':'true'})
        public.goto(base+'/search?'+trip)
        heading=public.get_by_role('heading',name=re.compile('Stays in.*Jaipur'))
        expect(heading).to_be_visible()
        expect(public.get_by_text('Prices for your dates',exact=False).first).to_be_visible()
        expect(public.get_by_text('The Grand Heritage Haveli',exact=True).first).to_be_visible()
        public.reload();assert 'availableOnly=true' in public.url
        print('PASS: signed-out Jaipur search, date-priced result and filter retained on refresh.',flush=True)
        guest=tab()
        # Fail only a harmless session-read once; the accessible retry must recover without submitting anything.
        boot='**/api/v1/session'; guest.route(boot,lambda route:route.fulfill(status=503,body='{}',content_type='application/json'))
        guest.goto(base+'/login');retry=guest.get_by_role('button',name='Retry session check');expect(retry).to_be_visible()
        guest.unroute(boot);retry.click();expect(retry).not_to_be_visible()
        guest.goto(base+'/register');guest.get_by_label('Name',exact=True).fill('Fixture Traveller')
        guest.get_by_label('Email',exact=True).fill('traveller-'+tag+'@example.test')
        guest.get_by_label('Password',exact=True).fill('Independent synthetic passenger '+tag);guest.get_by_role('button',name='Create account',exact=True).click();guest.wait_for_url('**/my-bookings')
        guest.goto(base+'/hotels/1?'+urlencode({'checkIn':future,'checkOut':future+datetime.timedelta(days=2)}))
        guest.get_by_role('button',name=re.compile('Reserve Stay')).click();guest.locator('#customerPhone').fill('0000000000')
        guest.get_by_role('button',name=re.compile('Reserve test hold')).click();guest.wait_for_url('**/sandbox-checkout')
        panel=guest.get_by_role('region',name='Sandbox checkout');panel.get_by_role('button',name='Start test payment',exact=True).click()
        panel.get_by_role('button',name='Simulate decline',exact=True).click()
        expect(panel.get_by_text('The test was declined.',exact=False)).to_be_visible()
        panel.get_by_role('button',name='Start another test attempt',exact=True).click()
        panel.get_by_role('button',name='Simulate success',exact=True).click()
        panel.get_by_role('button',name='View sandbox invoice',exact=True).click()
        expect(panel.get_by_role('region',name='Accessible sandbox invoice')).to_be_visible()
        panel.get_by_role('button',name='Continue to confirmation',exact=True).click();guest.wait_for_url('**/confirmation')
        reference=guest.locator('main .font-monospace').first.inner_text().strip()
        with guest.expect_download() as postcard:
            guest.get_by_role('button',name=re.compile('Download Postcard')).click()
        assert postcard.value.path().read_bytes()[:8]==b'\x89PNG\r\n\x1a\n'
        pdf=guest.request.get(base+'/api/v1/bookings/'+reference+'/confirmation-document')
        assert pdf.status==200 and pdf.body().startswith(b'%PDF')
        assert public.request.get(base+'/api/v1/bookings/'+reference+'/confirmation-document').status==404
        guest.get_by_role('link',name='Manage booking',exact=True).click()
        guest.wait_for_url('**/my-bookings')
        expect(guest.get_by_role('region',name='Booking history').get_by_role('button',name='View reservation')).to_be_visible()
        guest.get_by_role('button',name='Find a booking').click()
        expect(guest.get_by_label('Booking reference',exact=True)).to_be_visible()
        guest.goto(base+'/postcards')
        expect(guest.get_by_role('button',name='View postcard')).to_be_visible()
        guest.goto(base+'/inbox')
        expect(guest.get_by_role('heading',name='Booking inbox')).to_be_visible()
        expect(guest.get_by_role('button',name='Open booking').first).to_be_visible()
        print('PASS: quote/reserve, test decline and retry, private invoice and PDF, PNG, Manage booking, account history and inbox; guest fallback form visible.',flush=True)
        nofactor=tab();nofactor.goto(base+'/login')
        nofactor.get_by_label('Email',exact=True).fill('staff@example.test');nofactor.get_by_label('Password',exact=True).fill(staff_password)
        with nofactor.expect_response(lambda r:r.url.endswith('/auth/login')) as denied:nofactor.get_by_role('button',name='Sign in',exact=True).click()
        assert denied.value.status==403
        staff=tab(True);staff.goto(base+'/login');staff.get_by_label('Email',exact=True).fill('staff@example.test');staff.get_by_label('Password',exact=True).fill(staff_password)
        staff.get_by_role('button',name='Sign in',exact=True).click();staff.wait_for_url('**/admin')
        staff.goto(base+'/admin/hotels/1')
        staff.get_by_role('button',name='Room categories',exact=True).click()
        staff.get_by_label('Room category',exact=True).select_option(index=1)
        expect(staff.get_by_role('table',name='Stock by room category and night')).to_be_visible()
        staff.get_by_label('Reason for block',exact=True).fill('Synthetic maintenance walkthrough')
        staff.get_by_role('button',name='Add maintenance block').click()
        expect(staff.get_by_text('Synthetic maintenance walkthrough',exact=True)).to_be_visible()
        staff.get_by_label('Reason to release',exact=True).fill('Synthetic release walkthrough')
        staff.once('dialog',lambda dialog:dialog.accept())
        staff.get_by_role('button',name='Release block').click()
        expect(staff.get_by_text('Synthetic maintenance walkthrough · Released',exact=True)).to_be_visible()
        staff.get_by_role('link',name='Arrivals and departures',exact=True).click()
        staff.get_by_label('Booking reference (optional)').fill(reference)
        staff.get_by_role('button',name='Find stays').click()
        staff.get_by_role('button',name=re.compile('Open stay')).first.click()
        expect(staff.get_by_role('region',name='Staff booking details')).to_be_visible()
        staff.get_by_role('link',name='Reports',exact=True).click()
        expect(staff.get_by_role('heading',name='Occupancy and booking reports')).to_be_visible()
        staff.get_by_label('Property',exact=True).select_option(label='Azure Sands Beach Resort')
        staff.get_by_role('button',name='Run report').click()
        expect(staff.get_by_role('heading',name='Reservation trends')).to_be_visible(timeout=15000)
        staff.get_by_role('link',name='Sandbox payments',exact=True).click()
        expect(staff.get_by_role('region',name='Sandbox payment exceptions')).to_be_visible()
        staff.get_by_role('link',name='Audit log',exact=True).click()
        expect(staff.get_by_role('heading',name='Audit log')).to_be_visible()
        print('PASS: password-only staff denied; staff inventory block and release, stay lookup, reports, reconciliation and audit reached.',flush=True)
        br.close()
if __name__=='__main__':main()
