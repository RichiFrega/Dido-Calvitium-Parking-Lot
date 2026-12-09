#ifndef __FAN__
#define __FAN__

class Fan {
    public:
        virtual void setLevel(int percent) = 0;
};

#endif